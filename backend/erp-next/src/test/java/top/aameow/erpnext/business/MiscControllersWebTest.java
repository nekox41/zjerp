package top.aameow.erpnext.business;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.bind.annotation.*;
import top.aameow.erpnext.auth.CurrentUser;
import top.aameow.erpnext.files.PrivateFileStorage;
import top.aameow.erpnext.system.*;
import top.aameow.erpnext.tools.*;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT", matches="[0-9]+")
class MiscControllersWebTest {
    private static final String EMP="/api/business/employees", BLANK="/api/business/blank-maintenance",
        CONTRACT="/api/business/contracts/1", PDF="/api/tools/pdf-color-split", SYSTEM="/api/system";
    private final ObjectMapper json=new ObjectMapper();
    private final String schema="misc_"+UUID.randomUUID().toString().replace("-","");
    private final AnnotationConfigApplicationContext ctx=new AnnotationConfigApplicationContext();
    private JdbcTemplate admin, db;
    private MockMvc mvc;
    private Authentication user;

    @Configuration @EnableMethodSecurity @EnableTransactionManagement
    @Import({EmployeeArchiveController.class, BlankMaintenanceController.class, ContractRemovalController.class,
        SystemStatusController.class, ToolsController.class, PdfColorSplitService.class})
    static class Config {}

    // Standalone MVC does not install Spring Security's exception translation filter.
    @RestControllerAdvice
    static class Denied {
        @ExceptionHandler(AccessDeniedException.class)
        @ResponseStatus(org.springframework.http.HttpStatus.FORBIDDEN)
        void forbidden() {}
    }

    private Authentication login(long id,String... rights){
        var principal=new CurrentUser(id,"fixture","测试",null,"",List.of());
        var auth=new UsernamePasswordAuthenticationToken(principal,null,
            Arrays.stream(rights).map(SimpleGrantedAuthority::new).toList());
        SecurityContextHolder.getContext().setAuthentication(auth);
        return auth;
    }

    @BeforeEach void setup(@TempDir Path root) throws Exception {
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        String name=System.getProperty("user.name");
        admin=new JdbcTemplate(new DriverManagerDataSource(url,name,""));
        admin.execute("CREATE SCHEMA "+schema);
        var source=new DriverManagerDataSource(url+"?currentSchema="+schema,name,"");
        db=new JdbcTemplate(source);
        db.execute(Files.readString(Path.of("../../erp-next/db/schema.sql")));
        db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('fixture','unused','测试')");
        db.execute("INSERT INTO erp_identity_role(identity_id,role_id) SELECT 1,id FROM erp_role WHERE code='admin'");
        var upnp=mock(UpnpPortForwardingService.class);
        when(upnp.getStatus()).thenReturn(Map.of("enabled",false,"externalPort",8089,"internalPort",8089,"leaseSeconds",3600));
        var factory=ctx.getBeanFactory();
        factory.registerSingleton("jdbc",db);
        factory.registerSingleton("transactionManager",new DataSourceTransactionManager(source));
        factory.registerSingleton("storage",new PrivateFileStorage(root.toString()));
        factory.registerSingleton("mapper",json);
        factory.registerSingleton("upnp",upnp);
        ctx.register(Config.class);
        ctx.refresh();
        mvc=MockMvcBuilders.standaloneSetup(ctx.getBeansWithAnnotation(RestController.class).values().toArray())
            .setControllerAdvice(new Denied()).build();
        user=login(1,"employee:read","employee:write","partner:read","contract:write","workspace:read","identity:write");
    }

    @AfterEach void cleanup(){
        SecurityContextHolder.clearContext();
        ctx.close();
        admin.execute("DROP SCHEMA IF EXISTS "+schema+" CASCADE");
    }

    @Test void employeeValidation() throws Exception {
        for(String name:List.of("　","甲\0","甲".repeat(201))){
            mvc.perform(post(EMP).contentType("application/json").content(json.writeValueAsBytes(
                Map.of("fullName",name,"employeeType","operator")))).andExpect(status().isBadRequest());
        }
        mvc.perform(get(EMP).param("q","a\0b")).andExpect(status().isBadRequest());
        mvc.perform(multipart(EMP).file("profile","null".getBytes())).andExpect(status().isBadRequest());
        mvc.perform(get(EMP+"/99")).andExpect(status().isNotFound());
        mvc.perform(post(EMP).contentType("application/json").content("""
            {"fullName":"　张三　","employeeType":"operator","age":30}
            """)).andExpect(status().isOk()).andExpect(jsonPath("$.full_name").value("张三"));
        mvc.perform(get(EMP).param("type","　")).andExpect(jsonPath("$[0].age").value(30));
    }

    @Test void batchProtectsBothEmployeesAndCanBeCancelledOnce() throws Exception {
        db.execute("INSERT INTO erp_partner(name) VALUES('合作方')");
        db.execute("INSERT INTO erp_employee(full_name,employee_type,certificate_no) VALUES('甲','engineer','A'),('乙','engineer','B')");
        mvc.perform(post(BLANK).principal(user).contentType("application/json").content("""
            {"count":101,"partnerId":1,"managerId":1,"technicalId":2}
            """)).andExpect(status().isBadRequest());
        var result=mvc.perform(post(BLANK).principal(user).contentType("application/json").content("""
            {"count":1,"partnerId":1,"managerId":1,"technicalId":2}
            """)).andExpect(status().isOk()).andExpect(jsonPath("$.numbers.length()").value(1)).andReturn();
        String batch=json.readTree(result.getResponse().getContentAsByteArray()).get("batch").asText();
        mvc.perform(get(BLANK+"/"+batch)).andExpect(status().isOk()).andExpect(content().contentType("application/zip"));
        for(int id:List.of(1,2))mvc.perform(delete(EMP+"/"+id)).andExpect(status().isConflict());
        mvc.perform(delete(CONTRACT).principal(user)).andExpect(status().isConflict());
        mvc.perform(post(CONTRACT+"/cancel")).andExpect(status().isNoContent());
        mvc.perform(post(CONTRACT+"/cancel")).andExpect(status().isConflict());
        mvc.perform(get(BLANK+"/"+batch)).andExpect(status().isNotFound());
        mvc.perform(delete(CONTRACT).principal(user)).andExpect(status().isNoContent());
        mvc.perform(post(CONTRACT+"/cancel")).andExpect(status().isNotFound());
    }

    @Test void statusAndInvalidSettings() throws Exception {
        mvc.perform(get(SYSTEM+"/status").principal(user)).andExpect(status().isOk())
            .andExpect(jsonPath("$.database.status").value("UP"));
        for(String body:List.of("{\"externalPort\":\"abc\"}","{\"leaseSeconds\":-1}","{\"enabled\":null}")){
            mvc.perform(post(SYSTEM+"/upnp/refresh").principal(user).contentType("application/json").content(body))
                .andExpect(status().isBadRequest());
        }
        mvc.perform(get(SYSTEM+"/status").principal(login(2,"identity:write"))).andExpect(status().isForbidden());
    }

    @Test void foreignRequestDoesNotDestroyPdf() throws Exception {
        var bytes=new ByteArrayOutputStream();
        try(var pdf=new PDDocument()){
            pdf.addPage(new PDPage());
            pdf.save(bytes);
        }
        var file=new MockMultipartFile("file","test.pdf","application/pdf",bytes.toByteArray());
        var result=mvc.perform(multipart(PDF).file(file).principal(user)).andExpect(status().isOk())
            .andExpect(jsonPath("$.bwPageCount").value(1)).andReturn();
        String path=PDF+"/"+json.readTree(result.getResponse().getContentAsByteArray()).get("jobId").asText();
        mvc.perform(get(path+"/bw").principal(login(2,"workspace:read"))).andExpect(status().isNotFound());
        user=login(1,"workspace:read");
        mvc.perform(get(path+"/invalid").principal(user)).andExpect(status().isBadRequest());
        mvc.perform(get(path+"/bw").principal(user)).andExpect(status().isOk()).andExpect(content().contentType("application/pdf"));
    }

    @Test void permissionsPrecedeLookups() throws Exception {
        var denied=login(2);
        for(String path:List.of(EMP+"/99",BLANK+"/engineers",SYSTEM+"/status",PDF+"/missing/bw"))
            mvc.perform(get(path).principal(denied)).andExpect(status().isForbidden());
        mvc.perform(post(CONTRACT+"/cancel").principal(denied)).andExpect(status().isForbidden());
        mvc.perform(delete(CONTRACT+"/owned-projects/1").principal(user)).andExpect(status().isForbidden());
    }
}
