package renderseed;

import com.uteexpress.UteExpressApplication;
import com.uteexpress.catalog.service.ProductService;
import com.uteexpress.catalog.dto.ProductUpdateRequest;
import com.uteexpress.catalog.service.PublicCatalogService;
import com.uteexpress.common.exception.ApplicationException;
import com.uteexpress.identity.dto.RegistrationCommand;
import com.uteexpress.identity.service.RegistrationService;
import com.uteexpress.governance.service.CategoryService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.util.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(classes=UteExpressApplication.class, properties={
        "management.health.mail.enabled=false", "uteexpress.notifications.reconciliation-enabled=false"})
@Import(CandleDemoSeedIT.IsolatedPostgres.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class CandleDemoSeedIT {
    @TestConfiguration(proxyBeanMethods=false)
    static class IsolatedPostgres {
        @Bean @ServiceConnection PostgreSQLContainer postgres() { return new PostgreSQLContainer("postgres:17.6"); }
    }
    @Autowired PostgreSQLContainer postgres;
    @Autowired ConfigurableApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired AuthenticationManager authentication;
    @Autowired PublicCatalogService catalog;
    @Autowired ProductService products;
    Map<String,String> env;
    CandleDemoSeed seed;
    @BeforeEach void prepare() {
        // New owned database for each method: preserve append-only ledger/audit guards, no TRUNCATE/reset.
        env=CandleDemoSeedTest.environment(postgres.getJdbcUrl(),postgres.getHost(),postgres.getDatabaseName(),
                postgres.getUsername(),postgres.getPassword());
        seed=new CandleDemoSeed(context);
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    CandleDemoSeed.Result run() { return seed.run(CandleDemoSeed.Settings.read(env)); }
    void auth(String name) {
        SecurityContextHolder.getContext().setAuthentication(authentication.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated("annhien_"+name,env.get("DEMO_"+name.toUpperCase(Locale.ROOT)+"_PASSWORD"))));
    }
    @Test void startupDoesNotSeedAndFlywayValidatesFreshDatabase() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.users",Long.class)).isZero();
        var flyway=context.getBean(Flyway.class);
        assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }
    @Test void createsVerifiedAccountsWithRealAuthenticationAndApprovedPublicProducts() {
        var result=run();
        assertThat(result.accounts()).hasSize(5);
        for(var entry:result.accounts().entrySet()) {
            String role=entry.getKey().toUpperCase(Locale.ROOT);
            var row=jdbc.queryForMap("SELECT password_hash,status,email_verified_at FROM uteexpress.users WHERE id=?",entry.getValue());
            assertThat(row.get("status")).isEqualTo("ACTIVE"); assertThat(row.get("email_verified_at")).isNotNull();
            assertThat(passwords.matches(env.get("DEMO_"+role+"_PASSWORD"),(String)row.get("password_hash"))).isTrue();
            auth(entry.getKey());
            var authorities=SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                    .map(a->a.getAuthority()).filter(a->a.startsWith("ROLE_")).toList();
            assertThat(authorities).contains("ROLE_USER");
            assertThat(authorities).hasSize(role.equals("BUYER")?1:2);
            if(!role.equals("BUYER"))assertThat(authorities).contains("ROLE_"+role);
        }
        assertThat(jdbc.queryForObject("SELECT status FROM uteexpress.shops WHERE id=?",String.class,result.shopId())).isEqualTo("APPROVED");
        assertThat(catalog.products()).extracting(p->p.id()).containsAll(result.productIds());
        for(String table:List.of("orders","payments","refunds"))
            assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress."+table,Long.class)).isZero();
    }
    @Test void rerunPreservesHashesStocksPricesStatesAndCounts() {
        var first=run();
        var hashes=jdbc.queryForList("SELECT id,password_hash FROM uteexpress.users ORDER BY id");
        long auditCount=jdbc.queryForObject("SELECT count(*) FROM uteexpress.audit_logs",Long.class);
        jdbc.update("UPDATE uteexpress.products SET name='Vendor edited candle',stock=7,price=123456,status='HIDDEN' WHERE id=?",first.productIds().getFirst());
        jdbc.update("UPDATE uteexpress.categories SET slug='owner-edited-category' WHERE id=?",first.categoryId());
        assertThat(run()).isEqualTo(first);
        assertThat(jdbc.queryForList("SELECT id,password_hash FROM uteexpress.users ORDER BY id")).isEqualTo(hashes);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.audit_logs",Long.class)).isEqualTo(auditCount);
        assertThat(jdbc.queryForObject("SELECT stock FROM uteexpress.products WHERE id=?",Integer.class,first.productIds().getFirst())).isEqualTo(7);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.products",Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.categories",Long.class)).isEqualTo(1);
        assertThat(catalog.products()).extracting(p->p.id()).doesNotContain(first.productIds().getFirst());
    }
    @Test void buyerCannotManageVendorOrAdminAndVendorCannotReadForeignProducts() {
        var result=run(); auth("buyer");
        assertThatThrownBy(()->products.listCurrentShopProducts()).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(()->context.getBean(CategoryService.class).list(0)).isInstanceOf(AccessDeniedException.class);
        long foreign=jdbc.queryForObject("INSERT INTO uteexpress.users(email,normalized_email,username,normalized_username,password_hash,status) VALUES ('foreign@example.invalid','foreign@example.invalid','foreign','foreign',?,'DISABLED') RETURNING id",Long.class,passwords.encode(UUID.randomUUID().toString()));
        long shop=jdbc.queryForObject("INSERT INTO uteexpress.shops(owner_id,name,slug,pickup_address,status) VALUES (?,'Foreign','foreign','Synthetic','APPROVED') RETURNING id",Long.class,foreign);
        long product=jdbc.queryForObject("INSERT INTO uteexpress.products(shop_id,category_id,name,price,stock,status) VALUES (?,?,'Foreign candle',1000,1,'ACTIVE') RETURNING id",Long.class,shop,result.categoryId());
        auth("vendor");
        assertThatThrownBy(()->products.getCurrentShopProduct(product)).isInstanceOf(ApplicationException.class);
        var update=new ProductUpdateRequest(); update.setName("Tampered foreign candle");
        update.setPrice(BigDecimal.valueOf(1)); update.setStock(999); update.setCategoryId(result.categoryId()); update.setVersion(0L);
        assertThatThrownBy(()->products.update(product,update)).isInstanceOf(ApplicationException.class);
        assertThat(jdbc.queryForObject("SELECT name FROM uteexpress.products WHERE id=?",String.class,product)).isEqualTo("Foreign candle");
    }
    @Test void preservesCollidingRealAccountAndRollsBackEntireBatch() {
        context.getBean(RegistrationService.class).register(new RegistrationCommand(env.get("DEMO_BUYER_EMAIL"),"annhien_buyer",UUID.randomUUID().toString()));
        assertThatThrownBy(this::run).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.users",Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.user_roles ur JOIN uteexpress.roles r ON r.id=ur.role_id WHERE r.code='ADMIN'",Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.shops",Long.class)).isZero();
    }
    @Test void refusesPrivilegeRestorationAfterManualRevocation() {
        var result=run();
        jdbc.update("DELETE FROM uteexpress.user_roles WHERE user_id=? AND role_id=(SELECT id FROM uteexpress.roles WHERE code='SHIPPER')",result.accounts().get("shipper"));
        assertThatThrownBy(this::run).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.user_roles ur JOIN uteexpress.roles r ON r.id=ur.role_id WHERE ur.user_id=? AND r.code='SHIPPER'",Long.class,result.accounts().get("shipper"))).isZero();
    }
    @Test void publicVisibilityHonorsCategoryAndShopAvailability() {
        var result=run();
        jdbc.update("UPDATE uteexpress.categories SET active=false WHERE id=?",result.categoryId());
        assertThat(catalog.products()).isEmpty();
        jdbc.update("UPDATE uteexpress.categories SET active=true WHERE id=?",result.categoryId());
        jdbc.update("UPDATE uteexpress.shops SET status='SUSPENDED',moderation_reason='Disposable test' WHERE id=?",result.shopId());
        assertThat(catalog.products()).isEmpty();
    }
    @Test void packagedOneShotEntryPointSeedsOnlyWhenExplicitlyEnabledAndNeverLeaksCredentials(@TempDir Path classes) throws Exception {
        Path pkg=Files.createDirectory(classes.resolve("renderseed"));
        try(var files=Files.list(Path.of("target/test-classes/renderseed"))) {
            for(Path file:files.filter(p->p.getFileName().toString().equals("CandleDemoSeed.class")
                    ||p.getFileName().toString().startsWith("CandleDemoSeed$")).toList())
                Files.copy(file,pkg.resolve(file.getFileName()));
        }
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var command=List.of(java,"-Duser.timezone=UTC","-Dloader.path="+classes.toAbsolutePath(),
                "-Dloader.main=renderseed.CandleDemoSeed","-cp",
                Path.of("target/uteexpress-0.1.0-SNAPSHOT.jar").toAbsolutePath().toString(),
                "org.springframework.boot.loader.launch.PropertiesLauncher");
        for(boolean enabled:List.of(false,true,true)) {
            var builder=new ProcessBuilder(command).redirectErrorStream(true);
            var inherited=new HashMap<>(builder.environment()); builder.environment().clear();
            for(String key:List.of("SystemRoot","WINDIR","PATH","TEMP","TMP"))
                if(inherited.containsKey(key))builder.environment().put(key,inherited.get(key));
            builder.environment().putAll(env);
            if(!enabled)builder.environment().remove("DEMO_SEED_ENABLED");
            Process process=builder.start();
            if(!process.waitFor(90,TimeUnit.SECONDS)) { process.destroyForcibly(); fail("Owned one-shot test process timed out"); }
            String output=new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
            for(var input:env.entrySet())if(input.getKey().endsWith("_PASSWORD"))assertThat(output).doesNotContain(input.getValue());
            assertThat(process.exitValue()).as("Sanitized operator output: %s",output).isEqualTo(enabled?0:1);
            assertThat(output).contains(enabled?"DEMO_SEED_OK":"DEMO_SEED_FAILED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.users",Long.class)).isEqualTo(enabled?5:0);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.products",Long.class)).isEqualTo(3);
    }
}
