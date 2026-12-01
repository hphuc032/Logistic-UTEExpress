package renderseed;

import com.uteexpress.UteExpressApplication;
import com.uteexpress.identity.dto.RegistrationCommand;
import com.uteexpress.identity.service.RegistrationService;
import com.uteexpress.identity.repository.UserRepository;
import org.junit.jupiter.api.*;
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
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(classes=UteExpressApplication.class, properties={"management.health.mail.enabled=false","uteexpress.notifications.reconciliation-enabled=false"})
@Import(DemoShipperAccountIT.IsolatedDatabase.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class DemoShipperAccountIT {
    @TestConfiguration(proxyBeanMethods=false) static class IsolatedDatabase {
        @Bean @ServiceConnection PostgreSQLContainer postgres(){return new PostgreSQLContainer("postgres:17.6");}
    }
    @Autowired PostgreSQLContainer postgres;
    @Autowired ConfigurableApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    Map<String,String> env;
    @BeforeEach void setup() {
        env = new HashMap<>();
        env.put("DB_URL",postgres.getJdbcUrl()); env.put("DB_USERNAME",postgres.getUsername()); env.put("DB_PASSWORD",postgres.getPassword());
        env.put("DEMO_SEED_TARGET_HOST",postgres.getHost()); env.put("DEMO_SEED_TARGET_DATABASE",postgres.getDatabaseName());
        env.put("DEMO_SHIPPER_ENABLED","true"); env.put("DEMO_SHIPPER_CONFIRMATION",DemoShipperAccount.CONSENT);
        env.put("DEMO_ADMIN_PASSWORD",UUID.randomUUID().toString()); env.put("DEMO_SHIPPER_PASSWORD",UUID.randomUUID().toString());
        context.getBean(RegistrationService.class).register(new RegistrationCommand("admin@example.invalid","annhien_admin",env.get("DEMO_ADMIN_PASSWORD")));
        var users = context.getBean(UserRepository.class);
        var admin = users.findByNormalizedEmailOrNormalizedUsername("admin@example.invalid","annhien_admin").orElseThrow();
        admin.activateEmail(Instant.now()); users.saveAndFlush(admin);
        jdbc.update("INSERT INTO uteexpress.user_roles(user_id,role_id) SELECT ?,id FROM uteexpress.roles WHERE code='ADMIN'", admin.getId());
    }
    @Test void createsOneShipperWithAuditAndRerunDoesNotChangeHashesOrRoles() {
        var tool=new DemoShipperAccount(context); long id=tool.run(env);
        var rows=jdbc.queryForList("SELECT id,password_hash,status,token_version,version FROM uteexpress.users ORDER BY id");
        assertThat(rows).hasSize(2);
        assertThat(encoder.matches(env.get("DEMO_SHIPPER_PASSWORD"),(String)rows.get(1).get("password_hash"))).isTrue();
        assertThat(rows.get(1).get("status")).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForList("SELECT r.code FROM uteexpress.user_roles ur JOIN uteexpress.roles r ON r.id=ur.role_id WHERE user_id=? ORDER BY code",String.class,id)).containsExactly("SHIPPER","USER");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.audit_logs WHERE action='ROLE_GRANTED' AND target_id=?",Long.class,id)).isEqualTo(1);
        assertThat(tool.run(env)).isEqualTo(id);
        assertThat(jdbc.queryForList("SELECT id,password_hash,status,token_version,version FROM uteexpress.users ORDER BY id")).isEqualTo(rows);
        for(String table:List.of("shops","products","orders","payments"))assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress."+table,Long.class)).isZero();
    }
    @Test void wrongAdminPasswordDoesNotCreateAccount() {
        env.put("DEMO_ADMIN_PASSWORD",UUID.randomUUID().toString());
        assertThatThrownBy(()->new DemoShipperAccount(context).run(env)).isInstanceOf(org.springframework.security.core.AuthenticationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.users",Long.class)).isEqualTo(1);
    }
    @Test void unownedCollisionIsPreserved() {
        context.getBean(RegistrationService.class).register(new RegistrationCommand(DemoShipperAccount.EMAIL,DemoShipperAccount.USERNAME,env.get("DEMO_SHIPPER_PASSWORD")));
        var before=jdbc.queryForList("SELECT id,password_hash,status,token_version,version FROM uteexpress.users ORDER BY id");
        assertThatThrownBy(()->new DemoShipperAccount(context).run(env)).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForList("SELECT id,password_hash,status,token_version,version FROM uteexpress.users ORDER BY id")).isEqualTo(before);
    }
    @Test void wrongConfirmationAndUnsafeTargetAreRejected() {
        for(String field:List.of("DEMO_SHIPPER_ENABLED","DEMO_SHIPPER_CONFIRMATION","DEMO_SEED_TARGET_HOST")) {
            var invalid=new HashMap<>(env); invalid.remove(field);
            assertThatThrownBy(()->new DemoShipperAccount(context).run(invalid)).isInstanceOf(IllegalStateException.class);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.users",Long.class)).isEqualTo(1);
    }
    @Test void packagedEntryPointCreatesExactlyOneShipperWithoutPrintingSecrets(@TempDir Path classes) throws Exception {
        var pkg=Files.createDirectory(classes.resolve("renderseed"));
        try(var files=Files.list(Path.of("target/test-classes/renderseed"))) {
            for(var file:files.filter(p->p.getFileName().toString().equals("DemoShipperAccount.class")
                    || p.getFileName().toString().equals("CandleDemoSeed.class")
                    || p.getFileName().toString().startsWith("CandleDemoSeed$")).toList()) {
                Files.copy(file,pkg.resolve(file.getFileName()));
            }
        }
        String java=Path.of(System.getProperty("java.home"),"bin","java.exe").toString();
        var builder=new ProcessBuilder(java,"-Duser.timezone=UTC","-Dloader.path="+classes.toAbsolutePath(),
                "-Dloader.main=renderseed.DemoShipperAccount","-cp",Path.of("target/uteexpress-0.1.0-SNAPSHOT.jar").toAbsolutePath().toString(),
                "org.springframework.boot.loader.launch.PropertiesLauncher").redirectErrorStream(true);
        var inherited=new HashMap<>(builder.environment()); builder.environment().clear();
        for(String key:List.of("SystemRoot","WINDIR","PATH","TEMP","TMP"))if(inherited.containsKey(key))builder.environment().put(key,inherited.get(key));
        builder.environment().putAll(env);
        var process=builder.start();
        if(!process.waitFor(90,TimeUnit.SECONDS)){process.destroyForcibly();fail("Owned fixture process timed out");}
        String output=new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
        for(String key:List.of("DB_PASSWORD","DEMO_ADMIN_PASSWORD","DEMO_SHIPPER_PASSWORD"))assertThat(output).doesNotContain(env.get(key));
        assertThat(process.exitValue()).as("Sanitized output: %s",output).isZero();
        assertThat(output).contains("DEMO_SHIPPER_OK username=annhien_shipper2");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.users",Long.class)).isEqualTo(2);
    }
}
