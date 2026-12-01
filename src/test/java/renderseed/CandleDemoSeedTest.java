package renderseed;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.security.SecureRandom;
import static org.assertj.core.api.Assertions.*;

class CandleDemoSeedTest {
    static Map<String,String> environment(String url, String host, String database, String user, String password) {
        var env = new HashMap<String,String>();
        env.put("DEMO_SEED_ENABLED", "true"); env.put("DEMO_SEED_CONFIRMATION", CandleDemoSeed.MANIFEST);
        env.put("DEMO_ADMIN_ENABLED", "true"); env.put("DEMO_ADMIN_CONFIRMATION", "CREATE_NEW_DEMO_ADMIN_V1");
        env.put("DEMO_STAFF_ENABLED", "true");
        env.put("DB_URL", url); env.put("DB_USERNAME", user); env.put("DB_PASSWORD", password);
        env.put("DEMO_SEED_TARGET_HOST", host); env.put("DEMO_SEED_TARGET_DATABASE", database);
        for (String role : List.of("BUYER", "VENDOR", "ADMIN", "MANAGER", "SHIPPER")) {
            byte[] bytes = new byte[24]; new SecureRandom().nextBytes(bytes);
            env.put("DEMO_" + role + "_EMAIL", "candle-" + role.toLowerCase(Locale.ROOT) + "@example.invalid");
            env.put("DEMO_" + role + "_PASSWORD", Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
        }
        return env;
    }
    static Map<String,String> local() {
        return environment("jdbc:postgresql://127.0.0.1:5432/demo", "127.0.0.1", "demo", "fixture", "fixture-test-only");
    }
    @Test void rejectsAbsentOrWrongOptInBeforeConnecting() {
        assertThatThrownBy(() -> CandleDemoSeed.Settings.read(Map.of())).isInstanceOf(IllegalStateException.class);
        var env=local(); env.put("DEMO_SEED_CONFIRMATION", "YES");
        assertThatThrownBy(() -> CandleDemoSeed.Settings.read(env)).isInstanceOf(IllegalStateException.class);
        var absent=local(); absent.remove("DEMO_SEED_ENABLED");
        assertThatThrownBy(() -> CandleDemoSeed.Settings.read(absent)).isInstanceOf(IllegalStateException.class);
    }
    @Test void requiresSeparateAdminConsent() {
        var env=local(); env.remove("DEMO_ADMIN_CONFIRMATION");
        assertThatThrownBy(() -> CandleDemoSeed.Settings.read(env)).isInstanceOf(IllegalStateException.class);
    }
    @Test void requiresExactTargetAndVerifiedRemoteTls() {
        var env=local(); env.put("DEMO_SEED_TARGET_DATABASE", "other");
        assertThatThrownBy(() -> CandleDemoSeed.Settings.read(env)).isInstanceOf(IllegalStateException.class);
        var remote=environment("jdbc:postgresql://example.invalid/demo", "example.invalid", "demo", "u", "p");
        assertThatThrownBy(() -> CandleDemoSeed.Settings.read(remote)).isInstanceOf(IllegalStateException.class);
        remote.put("DB_URL", "jdbc:postgresql://example.invalid/demo?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory");
        assertThatCode(() -> CandleDemoSeed.Settings.read(remote)).doesNotThrowAnyException();
    }
    @Test void rejectsCredentialUrlAndCustomTlsBypass() {
        var env=local(); env.put("DB_URL", "jdbc:postgresql://127.0.0.1:5432/demo?password=secret");
        assertThatThrownBy(() -> CandleDemoSeed.Settings.read(env)).isInstanceOf(IllegalStateException.class);
        env.put("DB_URL", "jdbc:postgresql://127.0.0.1:5432/demo?sslfactory=org.postgresql.ssl.NonValidatingFactory");
        assertThatThrownBy(() -> CandleDemoSeed.Settings.read(env)).isInstanceOf(IllegalStateException.class);
    }
    @Test void rejectsWeakSharedOrMissingPasswordsAndInvalidEmail() {
        for(String value:List.of("short", "a".repeat(65), "密".repeat(30))) {
            var env=local(); env.put("DEMO_BUYER_PASSWORD",value);
            assertThatThrownBy(() -> CandleDemoSeed.Settings.read(env)).isInstanceOf(IllegalStateException.class);
        }
        var shared=local(); shared.put("DEMO_VENDOR_PASSWORD",shared.get("DEMO_BUYER_PASSWORD"));
        assertThatThrownBy(() -> CandleDemoSeed.Settings.read(shared)).isInstanceOf(IllegalStateException.class);
        var email=local(); email.put("DEMO_BUYER_EMAIL","not-an-email");
        assertThatThrownBy(() -> CandleDemoSeed.Settings.read(email)).isInstanceOf(IllegalStateException.class);
    }
    @Test void acceptsThreeAccountMinimumWithoutStaffAndRedactsSettings() {
        var env=local(); env.remove("DEMO_STAFF_ENABLED");
        var settings=CandleDemoSeed.Settings.read(env);
        assertThat(settings.toString()).isEqualTo("Settings[redacted]");
    }
}
