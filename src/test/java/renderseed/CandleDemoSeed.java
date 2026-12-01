package renderseed;

import com.uteexpress.UteExpressApplication;
import com.uteexpress.catalog.dto.ProductCreateRequest;
import com.uteexpress.catalog.service.ProductService;
import com.uteexpress.governance.dto.AuditEntry;
import com.uteexpress.governance.dto.CategoryRequest;
import com.uteexpress.governance.dto.ManagedRole;
import com.uteexpress.governance.service.AuditLogService;
import com.uteexpress.governance.service.CategoryService;
import com.uteexpress.governance.service.RoleGovernanceService;
import com.uteexpress.identity.dto.RegistrationCommand;
import com.uteexpress.identity.repository.RoleRepository;
import com.uteexpress.identity.repository.UserRepository;
import com.uteexpress.identity.repository.UserRoleRepository;
import com.uteexpress.identity.service.RegistrationService;
import com.uteexpress.identity.validation.PasswordPolicy;
import com.uteexpress.shop.dto.ShopRegistrationRequest;
import com.uteexpress.shop.service.ShopApprovalService;
import com.uteexpress.shop.service.ShopRegistrationService;
import jakarta.validation.Validation;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;

/** Explicit one-shot operator tool. Test classpath only: absent from the production JAR. */
public final class CandleDemoSeed {
    static final String MANIFEST = "RENDER_CANDLE_DEMO_V1";
    static final String SHOP_SLUG = "an-nhien-candle-demo";
    static final String CATEGORY_SLUG = "nen-thom-demo";
    private final ConfigurableApplicationContext context;
    private final JdbcTemplate jdbc;

    public CandleDemoSeed(ConfigurableApplicationContext context) {
        this.context = context;
        this.jdbc = context.getBean(JdbcTemplate.class);
    }

    public static void main(String[] args) {
        try {
            require(args.length == 0, "Arguments are forbidden; use the documented environment inputs.");
            Settings settings = Settings.read(System.getenv()); // Fail before opening any DB connection.
            SpringApplication app = new SpringApplication(UteExpressApplication.class, ValidateOnly.class);
            app.setAdditionalProfiles("prod");
            app.setDefaultProperties(Map.of(
                    "JWT_SECRET_BASE64", ephemeralKey(), "OTP_PEPPER_BASE64", ephemeralKey(),
                    "MAIL_HOST", "127.0.0.1", "MAIL_PORT", "1", "MAIL_FROM", "seed@example.invalid"));
            try (var context = app.run("--server.address=127.0.0.1", "--server.port=0",
                    "--uteexpress.notifications.reconciliation-enabled=false",
                    "--spring.jpa.hibernate.ddl-auto=validate", "--spring.sql.init.mode=never",
                    "--spring.flyway.clean-disabled=true", "--spring.main.banner-mode=off",
                    "--logging.level.root=OFF")) {
                Result result = new CandleDemoSeed(context).run(settings);
                // IDs/counts only. Never print input environment, exception detail, password or hash.
                System.out.println("DEMO_SEED_OK manifest=" + MANIFEST + " accounts=" + result.accounts().size()
                        + " shopId=" + result.shopId() + " categoryId=" + result.categoryId()
                        + " productIds=" + result.productIds());
            }
        } catch (Exception failure) {
            System.err.println("DEMO_SEED_FAILED: check opt-in, target, credentials and fixture collisions privately; no credential values printed.");
            System.exit(1);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** Only the one-shot entry point imports this: validate existing migrations, never migrate/clean. */
    @Configuration(proxyBeanMethods = false)
    static class ValidateOnly {
        @Bean FlywayMigrationStrategy validateOnlyMigrations() {
            return flyway -> {
                flyway.validate();
                require(flyway.info().pending().length == 0, "Migrate the reviewed application separately first.");
            };
        }
    }

    public Result run(Settings settings) {
        require(settings != null, "Explicit seed settings are required.");
        verifyTarget(settings);
        var previous = SecurityContextHolder.getContext();
        SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
        try {
            return new TransactionTemplate(context.getBean(PlatformTransactionManager.class))
                    .execute(status -> seed(settings));
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private void verifyTarget(Settings settings) {
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
            URI actual = target(connection.getMetaData().getURL());
            require(settings.host.equals(actual.getHost()) && settings.database.equals(actual.getPath().substring(1)),
                    "Connected target differs from the explicitly confirmed target.");
            return null;
        });
    }

    private Result seed(Settings settings) {
        jdbc.execute("SELECT pg_advisory_xact_lock(hashtext('" + MANIFEST + "'))");
        newAccounts.clear();
        Map<String, Long> accounts = new LinkedHashMap<>();
        Actor admin = settings.actors.get("admin");
        long adminId = account(admin, true);
        accounts.put("admin", adminId);
        authenticate(admin);
        long buyerId = account(settings.actors.get("buyer"), false);
        long vendorId = account(settings.actors.get("vendor"), false);
        require(newAccounts.contains(vendorId) || roles(vendorId).contains("VENDOR"),
                "Existing Vendor permission changed; preserve and review.");
        accounts.put("buyer", buyerId);
        accounts.put("vendor", vendorId);
        for (String role : List.of("manager", "shipper")) {
            Actor actor = settings.actors.get(role);
            if (actor != null) {
                long id = account(actor, false);
                accounts.put(role, id);
                // Never add privileges to existing rows, including a previously created demo user.
                if (!roles(id).contains(role.toUpperCase(Locale.ROOT))) {
                    require(newAccounts.contains(id), "Existing staff permissions changed; preserve and review.");
                    context.getBean(RoleGovernanceService.class).change(id, version(id),
                            ManagedRole.valueOf(role.toUpperCase(Locale.ROOT)), true);
                }
            }
        }

        Optional<Long> rememberedCategory = remembered("CATEGORY", "DEMO_CREATED");
        long categoryId = rememberedCategory.or(() -> ownedFixture("categories", "slug", CATEGORY_SLUG, "CATEGORY")).orElseGet(() -> {
            long id = context.getBean(CategoryService.class)
                    .create(new CategoryRequest("Nến thơm (demo)", CATEGORY_SLUG, null)).id();
            mark("CATEGORY", id);
            return id;
        });

        var shop = jdbc.queryForList("SELECT id, owner_id FROM uteexpress.shops WHERE slug=?", SHOP_SLUG);
        long shopId;
        if (shop.isEmpty()) {
            authenticate(settings.actors.get("vendor"));
            var created = context.getBean(ShopRegistrationService.class).register(new ShopRegistrationRequest(
                    "An Nhiên Candle", SHOP_SLUG,
                    "Cửa hàng nến thơm hư cấu phục vụ video báo cáo UTEExpress.",
                    "Địa chỉ demo — không dùng để giao hàng thực tế"));
            shopId = created.id();
            authenticate(admin);
            context.getBean(ShopApprovalService.class).approve(shopId, created.version());
            mark("SHOP", shopId);
        } else {
            require(shop.size() == 1 && ((Number) shop.getFirst().get("owner_id")).longValue() == vendorId,
                    "Shop collision; preserve existing data.");
            shopId = ((Number) shop.getFirst().get("id")).longValue();
            requireMarked("SHOP", shopId);
            require(roles(vendorId).contains("VENDOR"), "Existing Vendor permission changed; preserve and review.");
        }

        authenticate(settings.actors.get("vendor")); // Re-authenticate after approval/tokenVersion rotation.
        List<Long> products = new ArrayList<>();
        for (Candle candle : List.of(
                new Candle("LAVENDER", "Nến thơm Oải Hương 150g", "Hương oải hương nhẹ; sản phẩm demo hư cấu.", 199000, 30),
                new Candle("VANILLA", "Nến thơm Vanilla 150g", "Hương vanilla ấm; sản phẩm demo hư cấu.", 179000, 25),
                new Candle("LEMONGRASS", "Nến thơm Sả Chanh 150g", "Hương sả chanh tươi; sản phẩm demo hư cấu.", 159000, 40))) {
            String action = "DEMO_" + candle.key + "_CREATED";
            Optional<Long> rememberedProduct = remembered("PRODUCT", action);
            if (rememberedProduct.isPresent()) {
                long id = rememberedProduct.get();
                require(Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM uteexpress.products WHERE id=? AND shop_id=?)", Boolean.class, id, shopId)),
                        "Remembered product changed ownership or is missing; preserve and review.");
                products.add(id);
                continue;
            }
            List<Long> existing = jdbc.queryForList(
                    "SELECT id FROM uteexpress.products WHERE shop_id=? AND name=?", Long.class, shopId, candle.name);
            if (!existing.isEmpty()) {
                require(existing.size() == 1, "Ambiguous product key; preserve existing data.");
                requireMarked("PRODUCT", existing.getFirst());
                products.add(existing.getFirst());
                continue;
            }
            ProductCreateRequest request = new ProductCreateRequest();
            request.setName(candle.name); request.setDescription(candle.description);
            request.setPrice(BigDecimal.valueOf(candle.price)); request.setStock(candle.stock);
            request.setCategoryId(categoryId);
            long id = context.getBean(ProductService.class).create(request).id();
            products.add(id); mark("PRODUCT", id);
            context.getBean(AuditLogService.class).append(new AuditEntry(null, action, "PRODUCT", id,
                    Map.of(), Map.of(), MANIFEST));
        }
        return new Result(Map.copyOf(accounts), shopId, categoryId, List.copyOf(products));
    }

    private final Set<Long> newAccounts = new HashSet<>();

    private long account(Actor actor, boolean bootstrapAdmin) {
        var candidates = jdbc.queryForList("""
                SELECT id, normalized_email, normalized_username FROM uteexpress.users
                WHERE normalized_email=? OR normalized_username=?
                """, actor.email, actor.username);
        if (!candidates.isEmpty()) {
            require(candidates.size() == 1, "Identity collision; preserve existing accounts.");
            var row = candidates.getFirst();
            long id = ((Number) row.get("id")).longValue();
            require(actor.email.equals(row.get("normalized_email")) && actor.username.equals(row.get("normalized_username")),
                    "Identity collision; preserve existing accounts.");
            requireMarked("ACCOUNT", id);
            if (bootstrapAdmin) require(roles(id).contains("ADMIN"), "Existing administrator permissions changed.");
            return id;
        }
        context.getBean(RegistrationService.class).register(new RegistrationCommand(actor.email, actor.username, actor.password));
        var users = context.getBean(UserRepository.class);
        var user = users.findByNormalizedEmailOrNormalizedUsername(actor.email, actor.username).orElseThrow();
        user.activateEmail(Instant.now()); // Internal, explicit demo activation; no public bypass/OTP change.
        users.saveAndFlush(user);
        long id = user.getId();
        if (bootstrapAdmin) {
            // Sole bootstrap exception. NEW dedicated account only; extra ADMIN flag checked before connection.
            long roleId = context.getBean(RoleRepository.class).findByCode("ADMIN").orElseThrow().getId();
            context.getBean(UserRoleRepository.class).assign(id, roleId);
        }
        mark("ACCOUNT", id);
        newAccounts.add(id);
        return id;
    }

    private Optional<Long> ownedFixture(String table, String column, String value, String type) {
        // These identifiers are fixed internal constants, never environment/request inputs.
        var ids = jdbc.queryForList("SELECT id FROM uteexpress." + table + " WHERE " + column + "=?", Long.class, value);
        if (ids.isEmpty()) return Optional.empty();
        require(ids.size() == 1, "Ambiguous fixture key.");
        requireMarked(type, ids.getFirst());
        return Optional.of(ids.getFirst());
    }

    private Optional<Long> remembered(String type, String action) {
        var ids = jdbc.queryForList("SELECT DISTINCT target_id FROM uteexpress.audit_logs WHERE target_type=? AND action=? AND reason=?",
                Long.class, type, action, MANIFEST);
        require(ids.size() <= 1, "Ambiguous seed provenance; preserve and review.");
        return ids.stream().findFirst();
    }

    private Set<String> roles(long id) { return context.getBean(UserRoleRepository.class).findRoleCodes(id); }
    private long version(long id) { return jdbc.queryForObject("SELECT version FROM uteexpress.users WHERE id=?", Long.class, id); }
    private void authenticate(Actor actor) {
        var authenticated = context.getBean(AuthenticationManager.class).authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(actor.username, actor.password));
        SecurityContextHolder.getContext().setAuthentication(authenticated);
    }
    private void mark(String type, long id) {
        context.getBean(AuditLogService.class).append(new AuditEntry(null, "DEMO_CREATED", type, id,
                Map.of(), Map.of(), MANIFEST));
    }
    private void requireMarked(String type, long id) {
        require(Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM uteexpress.audit_logs
                WHERE action='DEMO_CREATED' AND target_type=? AND target_id=? AND reason=?)
                """, Boolean.class, type, id, MANIFEST)), "Existing data is not owned by this seed; preserve it.");
    }

    static final class Settings {
        private final String host;
        private final String database;
        private final Map<String, Actor> actors;
        private Settings(String host, String database, Map<String, Actor> actors) {
            this.host = host; this.database = database; this.actors = Map.copyOf(actors);
        }
        static Settings read(Map<String, String> env) {
            require("true".equals(env.get("DEMO_SEED_ENABLED"))
                    && MANIFEST.equals(env.get("DEMO_SEED_CONFIRMATION")), "Seed opt-in and confirmation required.");
            require("true".equals(env.get("DEMO_ADMIN_ENABLED"))
                    && "CREATE_NEW_DEMO_ADMIN_V1".equals(env.get("DEMO_ADMIN_CONFIRMATION")), "Separate ADMIN confirmation required.");
            URI url = target(required(env, "DB_URL"));
            String host = required(env, "DEMO_SEED_TARGET_HOST");
            String db = required(env, "DEMO_SEED_TARGET_DATABASE");
            require(host.equals(url.getHost()) && ("/" + db).equals(url.getPath())
                    && url.getUserInfo() == null, "Confirm the exact host/database; no credentials in DB_URL.");
            for (String parameter : Objects.toString(url.getQuery(), "").split("&")) {
                if (parameter.isEmpty()) continue;
                String key = parameter.split("=", 2)[0];
                require(Set.of("sslmode", "sslfactory", "connectTimeout", "socketTimeout", "ApplicationName", "loggerLevel").contains(key),
                        "Only documented non-credential JDBC URL parameters are allowed.");
                if (key.equals("loggerLevel")) require(parameter.equals("loggerLevel=OFF"), "Driver debug logging is forbidden.");
                if (key.equals("sslfactory")) require(parameter.equals("sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory"),
                        "Custom/unverified TLS factories are forbidden.");
            }
            require(Set.of("127.0.0.1", "localhost").contains(host)
                    || Arrays.asList(Objects.toString(url.getQuery(), "").split("&")).contains("sslmode=verify-full"),
                    "Remote PostgreSQL requires verified TLS.");
            required(env, "DB_USERNAME"); required(env, "DB_PASSWORD");
            Map<String, Actor> actors = new LinkedHashMap<>();
            List<String> names = new ArrayList<>(List.of("buyer", "vendor", "admin"));
            if ("true".equals(env.get("DEMO_STAFF_ENABLED"))) names.addAll(List.of("manager", "shipper"));
            for (String name : names) {
                String prefix = "DEMO_" + name.toUpperCase(Locale.ROOT);
                String email = required(env, prefix + "_EMAIL").trim().toLowerCase(Locale.ROOT);
                String password = required(env, prefix + "_PASSWORD");
                require(PasswordPolicy.isValid(password) && password.length() >= 16, "Use valid distinct passwords of at least 16 characters.");
                try (var factory = Validation.buildDefaultValidatorFactory()) {
                    require(factory.getValidator().validate(new SeedEmail(email)).isEmpty(), "Invalid demo email.");
                }
                actors.put(name, new Actor(email, "annhien_" + name, password));
            }
            require(actors.values().stream().map(a -> a.email).distinct().count() == actors.size(), "Distinct emails required.");
            require(actors.values().stream().map(a -> a.password).distinct().count() == actors.size(), "Distinct passwords required.");
            return new Settings(host, db, actors);
        }
        @Override public String toString() { return "Settings[redacted]"; }
    }

    private record Actor(String email, String username, String password) {
        @Override public String toString() { return "Actor[redacted]"; }
    }
    private record SeedEmail(@NotBlank @Email @Size(max = 254) String email) {}
    private record Candle(String key, String name, String description, int price, int stock) {}
    public record Result(Map<String, Long> accounts, long shopId, long categoryId, List<Long> productIds) {}
    private static String required(Map<String, String> env, String key) {
        String value = env.get(key); require(value != null && !value.isBlank(), "Required environment input missing: " + key); return value;
    }
    private static URI target(String url) {
        require(url != null && url.startsWith("jdbc:postgresql://"), "Expected PostgreSQL JDBC URL.");
        try { return URI.create(url.substring(5)); }
        catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("Invalid target URL."); }
    }
    private static String ephemeralKey() {
        byte[] key = new byte[32]; new SecureRandom().nextBytes(key); return Base64.getEncoder().encodeToString(key);
    }
    static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
