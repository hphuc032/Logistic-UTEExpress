package renderseed;

import com.uteexpress.UteExpressApplication;
import com.uteexpress.catalog.dto.ProductCreateRequest;
import com.uteexpress.catalog.service.ProductService;
import com.uteexpress.common.storage.UploadContent;
import com.uteexpress.governance.dto.AuditEntry;
import com.uteexpress.governance.dto.CategoryRequest;
import com.uteexpress.governance.service.AuditLogService;
import com.uteexpress.governance.service.CategoryService;
import com.uteexpress.identity.dto.RegistrationCommand;
import com.uteexpress.identity.repository.UserRepository;
import com.uteexpress.identity.service.RegistrationService;
import com.uteexpress.identity.validation.PasswordPolicy;
import com.uteexpress.shop.dto.ShopRegistrationRequest;
import com.uteexpress.shop.service.ShopApprovalService;
import com.uteexpress.shop.service.ShopRegistrationService;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;

/** Operator-only, test-classpath expansion: no startup runner/public endpoint. */
public final class DemoCatalogExpansion {
    static final String MANIFEST="RENDER_CATALOG_EXPANSION_V1";
    private final ConfigurableApplicationContext context;
    private final JdbcTemplate jdbc;
    public DemoCatalogExpansion(ConfigurableApplicationContext context){this.context=context;this.jdbc=context.getBean(JdbcTemplate.class);}
    public static void main(String[] args) {
        try {
            require(args.length==0,"No command-line inputs.");
            var env=System.getenv(); validate(env);
            Path root=Path.of(env.get("DEMO_MEDIA_OUTPUT")).toAbsolutePath().normalize();
            require(!Files.exists(root)||Files.isDirectory(root),"Invalid media root.");
            var app=new SpringApplication(UteExpressApplication.class,CandleDemoSeed.ValidateOnly.class);
            app.setAdditionalProfiles("prod");
            byte[] secret=new byte[32];new SecureRandom().nextBytes(secret);
            app.setDefaultProperties(Map.of("JWT_SECRET_BASE64",Base64.getEncoder().encodeToString(secret),
                    "OTP_PEPPER_BASE64",Base64.getEncoder().encodeToString(secret),"MAIL_HOST","127.0.0.1","MAIL_FROM","seed@example.invalid"));
            try(var c=app.run("--server.address=127.0.0.1","--server.port=0","--uteexpress.storage.root="+root,
                    "--uteexpress.notifications.reconciliation-enabled=false","--spring.jpa.hibernate.ddl-auto=validate",
                    "--spring.main.banner-mode=off","--logging.level.root=OFF")) {
                var result=new DemoCatalogExpansion(c).run(env);
                Path receipt=Path.of(env.get("DEMO_MEDIA_RECEIPT"));
                c.getBean(tools.jackson.databind.ObjectMapper.class).writeValue(receipt.toFile(),result);
                System.out.println("DEMO_EXPANSION_OK shops=3 products=9 images="+result.size());
            }
        } catch(Exception failure) {
            System.err.println("DEMO_EXPANSION_FAILED stage="+stage+"; transaction not confirmed. Credentials are not printed.");System.exit(1);
        } finally {SecurityContextHolder.clearContext();}
    }
    private static String stage="PREFLIGHT";
    static void validate(Map<String,String> env) {
        require("true".equals(env.get("DEMO_EXPANSION_ENABLED"))&&MANIFEST.equals(env.get("DEMO_EXPANSION_CONFIRMATION")),"Explicit expansion opt-in required.");
        URI target=URI.create(required(env,"DB_URL").substring(5));
        require(required(env,"DB_URL").startsWith("jdbc:postgresql://")&&target.getUserInfo()==null,"Invalid PostgreSQL URL.");
        require(required(env,"DEMO_SEED_TARGET_HOST").equals(target.getHost())&&("/"+required(env,"DEMO_SEED_TARGET_DATABASE")).equals(target.getPath()),"Wrong target.");
        boolean local=Set.of("127.0.0.1","localhost").contains(target.getHost());
        require(local||Objects.toString(target.getQuery(),"").equals("sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory&connectTimeout=10&socketTimeout=30&ApplicationName=uteexpress-demo-bootstrap"),"Verified TLS required for remote target.");
        required(env,"DB_USERNAME");required(env,"DB_PASSWORD");
        var seen=new HashSet<String>();
        for(String role:List.of("ADMIN","VENDOR","LAPTOP","FASHION")){
            String p=required(env,"DEMO_"+role+"_PASSWORD");
            require(PasswordPolicy.isValid(p)&&p.length()>=16&&seen.add(p),"Distinct valid credentials required.");
        }
        Path assets=Path.of(required(env,"DEMO_ASSET_DIR"));
        for(String file:List.of("candle-lavender.jpg","candle-vanilla.jpg","candle-lemongrass.jpg","laptop-study.png","laptop-work.png","laptop-creative.png","shirt.png","overshirt.png","trousers.png"))
            require(Files.isRegularFile(assets.resolve(file)),"Required asset missing.");
        required(env,"DEMO_MEDIA_OUTPUT");required(env,"DEMO_MEDIA_RECEIPT");
    }
    public List<Map<String,Object>> run(Map<String,String> env) {
        validate(env);
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>)con->{URI target=URI.create(con.getMetaData().getURL().substring(5));require(env.get("DEMO_SEED_TARGET_HOST").equals(target.getHost())&&("/"+env.get("DEMO_SEED_TARGET_DATABASE")).equals(target.getPath()),"Connected target mismatch.");return null;});
        var previous=SecurityContextHolder.getContext();SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
        try{return new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).execute(tx->seed(env));}
        finally{SecurityContextHolder.setContext(previous);}
    }
    private List<Map<String,Object>> seed(Map<String,String> env) {
        stage="AUTH_EXISTING";jdbc.execute("SELECT pg_advisory_xact_lock(hashtext('"+MANIFEST+"'))");
        authenticate("admin",env); long adminId=userId("annhien_admin");
        require(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM uteexpress.audit_logs WHERE target_type='ACCOUNT' AND target_id=? AND reason='RENDER_CANDLE_DEMO_V1' AND action='DEMO_CREATED')",Boolean.class,adminId)),"Expected demo administrator provenance missing.");
        var receipt=new ArrayList<Map<String,Object>>();
        stage="CANDLE_IMAGES";authenticate("vendor",env);
        long originalVendor=userId("annhien_vendor");
        long candles=jdbc.queryForObject("SELECT id FROM uteexpress.shops WHERE slug='an-nhien-candle-demo' AND owner_id=? AND status='APPROVED'",Long.class,originalVendor);
        var candleNames=List.of("Nến thơm Oải Hương 150g","Nến thơm Vanilla 150g","Nến thơm Sả Chanh 150g");
        var candleFiles=List.of("candle-lavender.jpg","candle-vanilla.jpg","candle-lemongrass.jpg");
        for(int i=0;i<3;i++){
            long id=jdbc.queryForObject("SELECT id FROM uteexpress.products WHERE shop_id=? AND name=?",Long.class,candles,candleNames.get(i));
            receipt.add(image(id,candleFiles.get(i),env));
        }
        for(String kind:List.of("laptop","fashion")){
            stage="CREATE_"+kind.toUpperCase(Locale.ROOT);authenticate("admin",env);
            long owner=account(kind,env);
            String slug=kind.equals("laptop")?"minh-an-laptop-demo":"moc-clothing-demo";
            String title=kind.equals("laptop")?"Minh An Laptop":"Mộc Clothing";
            var category=remembered("CATEGORY","EXP_"+kind.toUpperCase(Locale.ROOT));
            long categoryId;
            if(category.isPresent())categoryId=category.get();
            else{
                categoryId=context.getBean(CategoryService.class).create(new CategoryRequest(kind.equals("laptop")?"Laptop (demo)":"Quần áo (demo)",kind+"-demo",null)).id();
                mark("CATEGORY",categoryId,"EXP_"+kind.toUpperCase(Locale.ROOT));
            }
            long shopId;
            var shopIds=jdbc.queryForList("SELECT id FROM uteexpress.shops WHERE slug=? AND owner_id=?",Long.class,slug,owner);
            if(shopIds.isEmpty()){
                authenticate(kind,env);
                var shop=context.getBean(ShopRegistrationService.class).register(new ShopRegistrationRequest(title,slug,
                        kind.equals("laptop")?"Laptop học tập và làm việc. Cửa hàng và thông số hư cấu phục vụ báo cáo UTEExpress.":"Trang phục tối giản hằng ngày. Cửa hàng và sản phẩm hư cấu phục vụ báo cáo UTEExpress.",
                        "Địa chỉ demo — không giao hàng thực tế"));
                authenticate("admin",env);context.getBean(ShopApprovalService.class).approve(shop.id(),shop.version());shopId=shop.id();
                mark("SHOP",shopId,"EXP_"+kind.toUpperCase(Locale.ROOT));
            }else{require(shopIds.size()==1,"Shop key collision.");shopId=shopIds.getFirst();requireMarked("SHOP",shopId,"EXP_"+kind.toUpperCase(Locale.ROOT));}
            authenticate(kind,env);
            for(Item item:items(kind)){
                var remembered=remembered("PRODUCT","EXP_"+item.key);
                long id;
                if(remembered.isPresent()){
                    id=remembered.get();require(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM uteexpress.products WHERE id=? AND shop_id=?)",Boolean.class,id,shopId)),"Product ownership changed.");
                }else{
                    var dto=new ProductCreateRequest();dto.setName(item.name);dto.setDescription(item.description+" Ảnh minh họa tạo bằng AI; sản phẩm demo, không phải chào bán thực tế.");
                    dto.setPrice(BigDecimal.valueOf(item.price));dto.setStock(item.stock);dto.setCategoryId(categoryId);
                    id=context.getBean(ProductService.class).create(dto).id();mark("PRODUCT",id,"EXP_"+item.key);
                }
                receipt.add(image(id,item.file,env));
            }
        }
        stage="COMMIT";return List.copyOf(receipt);
    }
    private long account(String role,Map<String,String> env){
        String username="annhien_"+role,email="annhien."+role+"@example.invalid";
        var ids=jdbc.queryForList("SELECT id FROM uteexpress.users WHERE normalized_username=? OR normalized_email=?",Long.class,username,email);
        if(!ids.isEmpty()){
            require(ids.size()==1,"Identity collision.");long id=ids.getFirst();requireMarked("ACCOUNT",id,"EXP_"+role.toUpperCase(Locale.ROOT));
            require(Boolean.TRUE.equals(jdbc.queryForObject("SELECT normalized_username=? AND normalized_email=? FROM uteexpress.users WHERE id=?",Boolean.class,username,email,id)),"Identity collision.");return id;
        }
        context.getBean(RegistrationService.class).register(new RegistrationCommand(email,username,env.get("DEMO_"+role.toUpperCase(Locale.ROOT)+"_PASSWORD")));
        var users=context.getBean(UserRepository.class);var user=users.findByNormalizedEmailOrNormalizedUsername(email,username).orElseThrow();user.activateEmail(Instant.now());users.saveAndFlush(user);
        mark("ACCOUNT",user.getId(),"EXP_"+role.toUpperCase(Locale.ROOT));return user.getId();
    }
    private Map<String,Object> image(long productId,String file,Map<String,String> env){
        try{
            byte[] bytes=Files.readAllBytes(Path.of(env.get("DEMO_ASSET_DIR")).resolve(file));
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            var existing=remembered("PRODUCT_IMAGE","EXP_IMAGE_"+file.toUpperCase(Locale.ROOT).replace('-','_').replace('.','_'));
            long imageId;
            if(existing.isPresent()){
                imageId=existing.get();require(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM uteexpress.product_images WHERE id=? AND product_id=?)",Boolean.class,imageId,productId)),"Image ownership changed.");
            }else{
                require(jdbc.queryForObject("SELECT count(*) FROM uteexpress.product_images WHERE product_id=?",Long.class,productId)==0,"Preserve existing product images; operator review required.");
                imageId=context.getBean(ProductService.class).addImage(productId,new UploadContent(bytes,file,file.endsWith(".jpg")?"image/jpeg":"image/png"),"Ảnh minh họa sản phẩm").id();
                mark("PRODUCT_IMAGE",imageId,"EXP_IMAGE_"+file.toUpperCase(Locale.ROOT).replace('-','_').replace('.','_'));
            }
            String key=jdbc.queryForObject("SELECT storage_key FROM uteexpress.product_images WHERE id=?",String.class,imageId);
            Path stored=Path.of(env.get("DEMO_MEDIA_OUTPUT")).resolve(key);
            require(Files.isRegularFile(stored)&&Arrays.equals(bytes,Files.readAllBytes(stored)),"Media bytes missing/changed; never silently overwrite.");
            return Map.of("productId",productId,"imageId",imageId,"key",key,"sourceFile",file,"sha256",hash);
        }catch(java.io.IOException|GeneralSecurityException e){throw new IllegalStateException("Media operation failed.");}
    }
    private Optional<Long> remembered(String type,String action){
        var ids=jdbc.queryForList("SELECT DISTINCT target_id FROM uteexpress.audit_logs WHERE target_type=? AND action=? AND reason=?",Long.class,type,action,MANIFEST);
        require(ids.size()<=1,"Ambiguous provenance.");return ids.stream().findFirst();
    }
    private void requireMarked(String type,long id,String action){require(remembered(type,action).filter(found->found==id).isPresent(),"Existing row is not owned by this tool.");}
    private void mark(String type,long id,String action){context.getBean(AuditLogService.class).append(new AuditEntry(null,action,type,id,Map.of(),Map.of(),MANIFEST));}
    private long userId(String username){return jdbc.queryForObject("SELECT id FROM uteexpress.users WHERE normalized_username=?",Long.class,username);}
    private void authenticate(String role,Map<String,String> env){SecurityContextHolder.getContext().setAuthentication(context.getBean(AuthenticationManager.class).authenticate(UsernamePasswordAuthenticationToken.unauthenticated("annhien_"+role,env.get("DEMO_"+role.toUpperCase(Locale.ROOT)+"_PASSWORD"))));}
    private static List<Item> items(String kind){return kind.equals("laptop")?List.of(
            new Item("STUDY","Laptop Study 14 - 16GB/512GB","Laptop bạc 14 inch, RAM 16GB, SSD 512GB; cấu hình giả lập dành cho học tập.",12990000,12,"laptop-study.png"),
            new Item("WORK","Laptop Work 15 - 16GB/1TB","Laptop xám 15 inch, RAM 16GB, SSD 1TB; cấu hình giả lập dành cho văn phòng.",16990000,10,"laptop-work.png"),
            new Item("CREATIVE","Laptop Creative 16 - 32GB/1TB","Laptop đen 16 inch, RAM 32GB, SSD 1TB; cấu hình giả lập dành cho sáng tạo.",24990000,8,"laptop-creative.png")):
            List.of(new Item("SHIRT","Áo thun cotton trắng","Áo cổ tròn, tay ngắn, chất liệu cotton; size M minh họa.",199000,40,"shirt.png"),
                    new Item("OVERSHIRT","Áo sơ mi overshirt màu be","Áo dài tay, túi ngực, phom thoải mái; size M minh họa.",399000,25,"overshirt.png"),
                    new Item("TROUSERS","Quần dài xanh navy","Quần ống đứng, phong cách tối giản; size M minh họa.",349000,30,"trousers.png"));}
    private record Item(String key,String name,String description,long price,int stock,String file){}
    private static String required(Map<String,String> env,String key){String value=env.get(key);require(value!=null&&!value.isBlank(),"Missing input: "+key);return value;}
    private static void require(boolean ok,String message){if(!ok)throw new IllegalStateException(message);}
}
