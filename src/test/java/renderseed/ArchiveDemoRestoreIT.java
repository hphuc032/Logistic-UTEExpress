package renderseed;

import com.uteexpress.UteExpressApplication;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.assertThat;

/** Rebuild the archived fictional catalog in a fresh, owned PostgreSQL database. */
@SpringBootTest(classes=UteExpressApplication.class, properties={
        "management.health.mail.enabled=false", "uteexpress.notifications.reconciliation-enabled=false"})
@Import(ArchiveDemoRestoreIT.Database.class)
class ArchiveDemoRestoreIT {
    @TestConfiguration(proxyBeanMethods=false)
    static class Database {
        @Bean @ServiceConnection PostgreSQLContainer postgres() { return new PostgreSQLContainer("postgres:17.6"); }
    }
    @Autowired PostgreSQLContainer postgres;
    @Autowired ConfigurableApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @TempDir Path media;

    @Test void reconstructsThreeShopsNineProductsAndImagesWithoutOrdersAndRerunsSafely() throws Exception {
        Map<String,String> env = new HashMap<>(CandleDemoSeedTest.environment(postgres.getJdbcUrl(),
                postgres.getHost(),postgres.getDatabaseName(),postgres.getUsername(),postgres.getPassword()));
        for (String role : List.of("BUYER","VENDOR","ADMIN","MANAGER","SHIPPER"))
            env.put("DEMO_"+role+"_EMAIL","annhien."+role.toLowerCase()+"@example.invalid");
        new CandleDemoSeed(context).run(CandleDemoSeed.Settings.read(env));
        env.put("DEMO_OWNERS_ENABLED","true");
        env.put("DEMO_OWNERS_CONFIRMATION",DemoShopOwnerAccounts.CONSENT);
        env.put("DEMO_LAPTOP_PASSWORD",UUID.randomUUID().toString());
        env.put("DEMO_FASHION_PASSWORD",UUID.randomUUID().toString());
        new DemoShopOwnerAccounts(context).run(env);
        env.put("DEMO_EXPANSION_ENABLED","true");
        env.put("DEMO_EXPANSION_CONFIRMATION",DemoCatalogExpansion.MANIFEST);
        env.put("DEMO_ASSET_DIR",Path.of("docs/archive/demo-assets").toAbsolutePath().toString());
        // Storage bean root is configured per test invocation by Maven; use its actual root for verification.
        Path storage=Path.of(context.getEnvironment().getRequiredProperty("uteexpress.storage.root")).toAbsolutePath();
        env.put("DEMO_MEDIA_OUTPUT",storage.toString());
        env.put("DEMO_MEDIA_RECEIPT",media.resolve("receipt.json").toString());
        var expansion=new DemoCatalogExpansion(context);
        var result=expansion.run(env);
        assertThat(result).hasSize(9);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.shops WHERE status='APPROVED'",Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.products",Long.class)).isEqualTo(9);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.product_images",Long.class)).isEqualTo(9);
        for(var image:result) {
            Path source=Path.of(env.get("DEMO_ASSET_DIR")).resolve((String)image.get("sourceFile"));
            assertThat(Files.readAllBytes(storage.resolve((String)image.get("key")))).isEqualTo(Files.readAllBytes(source));
        }
        assertThat(expansion.run(env)).isEqualTo(result);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress.product_images",Long.class)).isEqualTo(9);
        for(String table:List.of("orders","payments","refunds"))
            assertThat(jdbc.queryForObject("SELECT count(*) FROM uteexpress."+table,Long.class)).isZero();
    }
}
