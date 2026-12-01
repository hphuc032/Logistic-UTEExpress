package renderseed;

import com.uteexpress.UteExpressApplication;
import com.uteexpress.governance.dto.AuditEntry;
import com.uteexpress.governance.service.AuditLogService;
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

/** Internal one-shot operator tool. Creates USER accounts only; VENDOR requires shop approval. */
public final class DemoShopOwnerAccounts {
    private static String stage="PREFLIGHT";
    static final String CONSENT="RENDER_SHOP_OWNER_ACCOUNTS_V1";
    static final String PROVENANCE="RENDER_CATALOG_EXPANSION_V1";
    private final ConfigurableApplicationContext context;
    private final JdbcTemplate jdbc;
    public DemoShopOwnerAccounts(ConfigurableApplicationContext context){this.context=context;this.jdbc=context.getBean(JdbcTemplate.class);}

    public static void main(String[] args){
        try{
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            require(args.length==0,"Arguments are forbidden.");
            Map<String,String> env=System.getenv();validate(env);
            var app=new SpringApplication(UteExpressApplication.class,CandleDemoSeed.ValidateOnly.class);
            app.setAdditionalProfiles("prod");
            byte[] key=new byte[32];new SecureRandom().nextBytes(key);
            app.setDefaultProperties(Map.of("JWT_SECRET_BASE64",Base64.getEncoder().encodeToString(key),
                    "OTP_PEPPER_BASE64",Base64.getEncoder().encodeToString(key),"MAIL_HOST","127.0.0.1","MAIL_FROM","seed@example.invalid"));
            stage="CONTEXT_START";
            try(var c=app.run("--server.address=127.0.0.1","--server.port=0","--uteexpress.notifications.reconciliation-enabled=false",
                    "--spring.jpa.hibernate.ddl-auto=validate","--spring.main.banner-mode=off","--logging.level.root=OFF")){
                stage="CREATE_OR_VERIFY";Map<String,Long> result=new DemoShopOwnerAccounts(c).run(env);
                System.out.println("DEMO_OWNERS_OK accounts=2 laptopId="+result.get("laptop")+" fashionId="+result.get("fashion"));
            }
        }catch(Exception failure){
            String diagnostic=failure.getClass().getSimpleName();Throwable cause=failure.getCause();
            for(int i=0;i<20&&cause!=null;i++,cause=cause.getCause()){
                diagnostic+="/"+cause.getClass().getSimpleName();
                if(cause instanceof org.springframework.beans.factory.BeanCreationException bean)diagnostic+="["+bean.getBeanName()+"]";
                if(cause instanceof java.sql.SQLException sql)diagnostic+="[SQLSTATE="+sql.getSQLState()+"]";
                if(cause.getCause()==null&&cause.getStackTrace().length>0)diagnostic+="@"+cause.getStackTrace()[0].getClassName()+":"+cause.getStackTrace()[0].getLineNumber();
            }
            System.err.println("DEMO_OWNERS_FAILED stage="+stage+" types="+diagnostic+"; no credential values or exception messages printed.");System.exit(1);
        }finally{SecurityContextHolder.clearContext();}
    }

    static void validate(Map<String,String> env){
        require("true".equals(env.get("DEMO_OWNERS_ENABLED"))&&CONSENT.equals(env.get("DEMO_OWNERS_CONFIRMATION")),"Explicit owner-account opt-in required.");
        String raw=required(env,"DB_URL");require(raw.startsWith("jdbc:postgresql://"),"Expected PostgreSQL.");
        URI uri;
        try{uri=URI.create(raw.substring(5));}catch(IllegalArgumentException invalid){throw new IllegalStateException("Invalid target.");}
        require(uri.getUserInfo()==null&&required(env,"DEMO_SEED_TARGET_HOST").equals(uri.getHost())
                &&("/"+required(env,"DEMO_SEED_TARGET_DATABASE")).equals(uri.getPath()),"Wrong target.");
        String query=Objects.toString(uri.getQuery(),"");
        if(Set.of("127.0.0.1","localhost").contains(uri.getHost())){
            require(query.isEmpty()||query.equals("loggerLevel=OFF"),"Unexpected local URL parameters.");
        }else{
            require(query.equals("sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory&connectTimeout=10&socketTimeout=30&ApplicationName=uteexpress-demo-bootstrap"),"Verified remote TLS required.");
        }
        required(env,"DB_USERNAME");required(env,"DB_PASSWORD");
        String laptop=required(env,"DEMO_LAPTOP_PASSWORD"),fashion=required(env,"DEMO_FASHION_PASSWORD");
        require(PasswordPolicy.isValid(laptop)&&laptop.length()>=16&&PasswordPolicy.isValid(fashion)&&fashion.length()>=16
                &&!laptop.equals(fashion),"Distinct strong valid passwords required.");
    }

    public Map<String,Long> run(Map<String,String> env){
        validate(env);
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>)con->{
            URI actual=URI.create(con.getMetaData().getURL().substring(5));
            require(env.get("DEMO_SEED_TARGET_HOST").equals(actual.getHost())&&("/"+env.get("DEMO_SEED_TARGET_DATABASE")).equals(actual.getPath()),"Connected target mismatch.");return null;
        });
        var previous=SecurityContextHolder.getContext();SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
        try{return new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).execute(tx->{
            jdbc.execute("SELECT pg_advisory_xact_lock(hashtext('"+PROVENANCE+"'))");
            Map<String,Long> result=new LinkedHashMap<>();
            for(String role:List.of("laptop","fashion"))result.put(role,createOrVerify(role,env));
            return Map.copyOf(result);
        });}finally{SecurityContextHolder.setContext(previous);}
    }

    private long createOrVerify(String role,Map<String,String> env){
        String username="annhien_"+role,email="annhien."+role+"@example.invalid",action="EXP_"+role.toUpperCase(Locale.ROOT);
        String password=env.get("DEMO_"+role.toUpperCase(Locale.ROOT)+"_PASSWORD");
        var ids=jdbc.queryForList("SELECT id FROM uteexpress.users WHERE normalized_username=? OR normalized_email=?",Long.class,username,email);
        long id;
        if(ids.isEmpty()){
            context.getBean(RegistrationService.class).register(new RegistrationCommand(email,username,password));
            var users=context.getBean(UserRepository.class);
            var user=users.findByNormalizedEmailOrNormalizedUsername(email,username).orElseThrow();
            user.activateEmail(Instant.now());users.saveAndFlush(user);id=user.getId();
            context.getBean(AuditLogService.class).append(new AuditEntry(null,action,"ACCOUNT",id,Map.of(),Map.of(),PROVENANCE));
        }else{
            require(ids.size()==1,"Identity collision; preserve existing accounts.");id=ids.getFirst();
            require(Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT normalized_username=? AND normalized_email=? AND EXISTS(
                        SELECT 1 FROM uteexpress.audit_logs WHERE target_id=users.id AND target_type='ACCOUNT' AND action=? AND reason=?)
                    FROM uteexpress.users WHERE id=?
                    """,Boolean.class,username,email,action,PROVENANCE,id)),"Unowned identity collision; preserve existing account.");
        }
        // Verify real authentication without granting VENDOR/ADMIN or rotating any existing password.
        var authenticated=context.getBean(AuthenticationManager.class).authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(username,password));
        require(authenticated.isAuthenticated(),"Account authentication failed.");
        require(context.getBean(UserRoleRepository.class).findRoleCodes(id).contains("USER"),"Expected base role missing.");
        return id;
    }
    private static String required(Map<String,String> env,String key){String value=env.get(key);require(value!=null&&!value.isBlank(),"Missing input: "+key);return value;}
    private static void require(boolean condition,String message){if(!condition)throw new IllegalStateException(message);}
}
