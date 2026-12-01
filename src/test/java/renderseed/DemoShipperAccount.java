package renderseed;

import com.uteexpress.UteExpressApplication;
import com.uteexpress.governance.dto.AuditEntry;
import com.uteexpress.governance.dto.ManagedRole;
import com.uteexpress.governance.service.AuditLogService;
import com.uteexpress.governance.service.RoleGovernanceService;
import com.uteexpress.identity.dto.RegistrationCommand;
import com.uteexpress.identity.repository.UserRepository;
import com.uteexpress.identity.repository.UserRoleRepository;
import com.uteexpress.identity.service.RegistrationService;
import com.uteexpress.identity.validation.PasswordPolicy;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.net.URI;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;

/** One-shot, test-classpath-only operator. Never included in the deployed application. */
public final class DemoShipperAccount {
    static final String USERNAME = "annhien_shipper2";
    static final String EMAIL = "annhien.shipper2@example.invalid";
    static final String CONSENT = "RENDER_EXTRA_SHIPPER_V1";
    private final ConfigurableApplicationContext context;
    private final JdbcTemplate jdbc;
    public DemoShipperAccount(ConfigurableApplicationContext context) {
        this.context = context; this.jdbc = context.getBean(JdbcTemplate.class);
    }
    public static void main(String[] args) {
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            require(args.length == 0, "No arguments permitted.");
            Map<String,String> env = System.getenv(); validate(env);
            byte[] key = new byte[32]; new SecureRandom().nextBytes(key);
            var app = new SpringApplication(UteExpressApplication.class, CandleDemoSeed.ValidateOnly.class);
            app.setAdditionalProfiles("prod");
            app.setDefaultProperties(Map.of("JWT_SECRET_BASE64", Base64.getEncoder().encodeToString(key),
                    "OTP_PEPPER_BASE64", Base64.getEncoder().encodeToString(key),
                    "MAIL_HOST", "127.0.0.1", "MAIL_FROM", "seed@example.invalid"));
            try (var c = app.run("--server.address=127.0.0.1", "--server.port=0",
                    "--uteexpress.notifications.reconciliation-enabled=false", "--spring.jpa.hibernate.ddl-auto=validate",
                    "--spring.main.banner-mode=off", "--logging.level.root=OFF")) {
                long id = new DemoShipperAccount(c).run(env);
                System.out.println("DEMO_SHIPPER_OK username=" + USERNAME + " id=" + id + " roles=USER,SHIPPER");
            }
        } catch (Exception failure) {
            System.err.println("DEMO_SHIPPER_FAILED type=" + failure.getClass().getSimpleName()
                    + "; check private inputs, account collision or connectivity. No secret values printed.");
            System.exit(1);
        } finally { SecurityContextHolder.clearContext(); }
    }
    static void validate(Map<String,String> env) {
        require("true".equals(env.get("DEMO_SHIPPER_ENABLED")) && CONSENT.equals(env.get("DEMO_SHIPPER_CONFIRMATION")), "Explicit opt-in required.");
        String raw = required(env, "DB_URL"); require(raw.startsWith("jdbc:postgresql://"), "Expected PostgreSQL.");
        URI uri = URI.create(raw.substring(5));
        require(uri.getUserInfo() == null && required(env,"DEMO_SEED_TARGET_HOST").equals(uri.getHost())
                && ("/" + required(env,"DEMO_SEED_TARGET_DATABASE")).equals(uri.getPath()), "Wrong target.");
        if (!Set.of("localhost","127.0.0.1").contains(uri.getHost())) {
            require("dpg-dbhpqq0n74is73eni0o0-a.oregon-postgres.render.com".equals(uri.getHost())
                    && "/uteexpress".equals(uri.getPath()), "Unapproved remote database.");
            require("sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory&connectTimeout=10&socketTimeout=30&ApplicationName=uteexpress-demo-bootstrap".equals(uri.getQuery()), "Verified TLS required.");
        } else require(uri.getQuery() == null || uri.getQuery().equals("loggerLevel=OFF"), "Unexpected parameters.");
        required(env,"DB_USERNAME"); required(env,"DB_PASSWORD"); required(env,"DEMO_ADMIN_PASSWORD");
        String password = required(env,"DEMO_SHIPPER_PASSWORD");
        require(password.length() >= 16 && PasswordPolicy.isValid(password)
                && !password.equals(env.get("DEMO_ADMIN_PASSWORD")), "Distinct valid password required.");
    }
    public long run(Map<String,String> env) {
        validate(env);
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) con -> {
            URI actual = URI.create(con.getMetaData().getURL().substring(5));
            require(env.get("DEMO_SEED_TARGET_HOST").equals(actual.getHost())
                    && ("/" + env.get("DEMO_SEED_TARGET_DATABASE")).equals(actual.getPath()), "Connected target mismatch.");
            return null;
        });
        var previous = SecurityContextHolder.getContext();
        SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
        try {
            var admin = context.getBean(AuthenticationManager.class).authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated("annhien_admin", env.get("DEMO_ADMIN_PASSWORD")));
            require(admin.isAuthenticated() && admin.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")), "Active Admin authentication required.");
            SecurityContextHolder.getContext().setAuthentication(admin);
            return new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).execute(tx -> {
                jdbc.execute("SELECT pg_advisory_xact_lock(hashtext('" + CONSENT + "'))");
                var matches = jdbc.queryForList("SELECT id FROM uteexpress.users WHERE normalized_username=? OR normalized_email=?", Long.class, USERNAME, EMAIL);
                long id;
                if (matches.isEmpty()) {
                    context.getBean(RegistrationService.class).register(new RegistrationCommand(EMAIL, USERNAME, env.get("DEMO_SHIPPER_PASSWORD")));
                    var users = context.getBean(UserRepository.class);
                    var user = users.findByNormalizedEmailOrNormalizedUsername(EMAIL, USERNAME).orElseThrow();
                    user.activateEmail(Instant.now()); users.saveAndFlush(user); id = user.getId();
                    context.getBean(RoleGovernanceService.class).change(id, user.getVersion(), ManagedRole.SHIPPER, true);
                    var principal = (com.uteexpress.security.authentication.UteExpressPrincipal) admin.getPrincipal();
                    context.getBean(AuditLogService.class).append(new AuditEntry(principal.userId(), "DEMO_SHIPPER_CREATED", "ACCOUNT", id, Map.of(), Map.of(), CONSENT));
                } else {
                    require(matches.size() == 1, "Preserve existing identity collision."); id = matches.getFirst();
                    require(Boolean.TRUE.equals(jdbc.queryForObject("""
                            SELECT normalized_username=? AND normalized_email=? AND EXISTS(
                              SELECT 1 FROM uteexpress.audit_logs WHERE target_type='ACCOUNT' AND target_id=users.id
                                AND action='DEMO_SHIPPER_CREATED' AND reason=?)
                            FROM uteexpress.users WHERE id=?
                            """, Boolean.class, USERNAME, EMAIL, CONSENT, id)), "Preserve unowned account.");
                }
                require(context.getBean(UserRoleRepository.class).findRoleCodes(id).equals(Set.of("USER","SHIPPER")), "Unexpected account roles.");
                var shipper = context.getBean(AuthenticationManager.class).authenticate(
                        UsernamePasswordAuthenticationToken.unauthenticated(USERNAME, env.get("DEMO_SHIPPER_PASSWORD")));
                require(shipper.isAuthenticated(), "Shipper authentication failed.");
                return id;
            });
        } finally { SecurityContextHolder.setContext(previous); }
    }
    private static String required(Map<String,String> env, String key) {
        String value = env.get(key); require(value != null && !value.isBlank(), "Missing private input."); return value;
    }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
