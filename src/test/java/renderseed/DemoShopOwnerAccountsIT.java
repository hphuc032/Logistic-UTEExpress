package renderseed;

import com.uteexpress.UteExpressApplication;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(classes=UteExpressApplication.class,properties={"management.health.mail.enabled=false","uteexpress.notifications.reconciliation-enabled=false"})
@Import(DemoShopOwnerAccountsIT.IsolatedDatabase.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class DemoShopOwnerAccountsIT {
    @TestConfiguration(proxyBeanMethods=false) static class IsolatedDatabase{
        @Bean @ServiceConnection PostgreSQLContainer postgres(){return new PostgreSQLContainer("postgres:17.6");}
    }
    @Autowired PostgreSQLContainer postgres;
    @Autowired ConfigurableApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    Map<String,String> env;
    @BeforeEach void prepare(){
        env=new HashMap<>();env.put("DB_URL",postgres.getJdbcUrl());env.put("DB_USERNAME",postgres.getUsername());env.put("DB_PASSWORD",postgres.getPassword());
        env.put("DEMO_SEED_TARGET_HOST",postgres.getHost());env.put("DEMO_SEED_TARGET_DATABASE",postgres.getDatabaseName());
        env.put("DEMO_OWNERS_ENABLED","true");env.put("DEMO_OWNERS_CONFIRMATION",DemoShopOwnerAccounts.CONSENT);
        env.put("DEMO_LAPTOP_PASSWORD",UUID.randomUUID().toString());env.put("DEMO_FASHION_PASSWORD",UUID.randomUUID().toString());
    }
    @Test void createsOnlyTwoActiveUserAccountsAndRerunPreservesHashes(){
        var tool=new DemoShopOwnerAccounts(context);var ids=tool.run(env);
        var initial=jdbc.queryForList("SELECT id,password_hash,version,token_version FROM uteexpress.users ORDER BY id");
        assertThat(ids).hasSize(2);
        for(String role:List.of("laptop","fashion")){
            var row=jdbc.queryForMap("SELECT password_hash,status,email_verified_at FROM uteexpress.users WHERE id=?",ids.get(role));
            assertThat(row.get("status")).isEqualTo("ACTIVE");assertThat(row.get("email_verified_at")).isNotNull();
            assertThat(passwords.matches(env.get("DEMO_"+role.toUpperCase(Locale.ROOT)+"_PASSWORD"),(String)row.get("password_hash"))).isTrue();
            assertThat(jdbc.queryForList("SELECT r.code FROM uteexpress.user_roles ur JOIN uteexpress.roles r ON r.id=ur.role_id WHERE user_id=?",String.class,ids.get(role))).containsExactly("USER");
        }
        assertThat(tool.run(env)).isEqualTo(ids);
        assertThat(jdbc.queryForList("SELECT id,password_hash,version,token_version FROM uteexpress.users ORDER BY id")).isEqualTo(initial);
        for(String table:List.of("shops","products","orders","payments","refunds"))assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress."+table,Long.class)).isZero();
        var wrong=new HashMap<>(env);wrong.put("DEMO_FASHION_PASSWORD",UUID.randomUUID().toString());
        assertThatThrownBy(()->tool.run(wrong)).isInstanceOf(org.springframework.security.core.AuthenticationException.class);
        assertThat(jdbc.queryForList("SELECT id,password_hash,version,token_version FROM uteexpress.users ORDER BY id")).isEqualTo(initial);
    }
    @Test void unownedCollisionRollsBackEarlierNewAccount(){
        jdbc.update("INSERT INTO uteexpress.users(email,normalized_email,username,normalized_username,password_hash,status) VALUES ('annhien.fashion@example.invalid','annhien.fashion@example.invalid','annhien_fashion','annhien_fashion',?,'DISABLED')",passwords.encode(UUID.randomUUID().toString()));
        assertThatThrownBy(()->new DemoShopOwnerAccounts(context).run(env)).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.users",Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.audit_logs",Long.class)).isZero();
    }
    @Test void entryPointRequiresConsentThenCreatesAndReplaysWithoutSecrets(@TempDir Path classes)throws Exception{
        Path pkg=Files.createDirectory(classes.resolve("renderseed"));
        try(var files=Files.list(Path.of("target/test-classes/renderseed"))){for(Path file:files.filter(p->
                p.getFileName().toString().equals("DemoShopOwnerAccounts.class")||p.getFileName().toString().equals("CandleDemoSeed.class")||p.getFileName().toString().startsWith("CandleDemoSeed$")).toList())Files.copy(file,pkg.resolve(file.getFileName()));}
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        for(boolean enabled:List.of(false,true,true)){
            var builder=new ProcessBuilder(java,"-Dloader.path="+classes.toAbsolutePath(),"-Dloader.main=renderseed.DemoShopOwnerAccounts","-cp",Path.of("target/uteexpress-0.1.0-SNAPSHOT.jar").toAbsolutePath().toString(),"org.springframework.boot.loader.launch.PropertiesLauncher").redirectErrorStream(true);
            var inherited=new HashMap<>(builder.environment());builder.environment().clear();for(String key:List.of("SystemRoot","WINDIR","PATH","TEMP","TMP"))if(inherited.containsKey(key))builder.environment().put(key,inherited.get(key));
            builder.environment().putAll(env);if(!enabled)builder.environment().remove("DEMO_OWNERS_ENABLED");
            var process=builder.start();if(!process.waitFor(90,TimeUnit.SECONDS)){process.destroyForcibly();fail("Owned fixture process timed out");}
            String output=new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
            for(String key:List.of("DB_PASSWORD","DEMO_LAPTOP_PASSWORD","DEMO_FASHION_PASSWORD"))assertThat(output).doesNotContain(env.get(key));
            assertThat(process.exitValue()).as("Sanitized output: %s",output).isEqualTo(enabled?0:1);assertThat(output).contains(enabled?"DEMO_OWNERS_OK":"DEMO_OWNERS_FAILED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.users",Long.class)).isEqualTo(enabled?2:0);
        }
    }
    @Test void invalidInputsFailBeforeAnyMutation(){
        var tool=new DemoShopOwnerAccounts(context);
        for(String field:List.of("DEMO_OWNERS_ENABLED","DEMO_OWNERS_CONFIRMATION","DB_PASSWORD")){
            var invalid=new HashMap<>(env);invalid.remove(field);assertThatThrownBy(()->tool.run(invalid)).isInstanceOf(IllegalStateException.class);
        }
        var wrong=new HashMap<>(env);wrong.put("DEMO_SEED_TARGET_DATABASE","other");assertThatThrownBy(()->tool.run(wrong)).isInstanceOf(IllegalStateException.class);
        var shared=new HashMap<>(env);shared.put("DEMO_FASHION_PASSWORD",shared.get("DEMO_LAPTOP_PASSWORD"));assertThatThrownBy(()->tool.run(shared)).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.users",Long.class)).isZero();
    }
}
