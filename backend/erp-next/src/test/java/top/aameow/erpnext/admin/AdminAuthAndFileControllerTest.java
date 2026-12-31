package top.aameow.erpnext.admin;

import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.*;
import top.aameow.erpnext.files.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminAuthAndFileControllerTest {
    private final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    private final PasswordEncoder encoder=mock(PasswordEncoder.class);
    private final AdminController accounts=new AdminController(jdbc,encoder);
    private final Authentication admin=user(1,"admin","identity:write");
    private final Authentication owner=user(2,"staff","file:upload","file:read");
    @TempDir Path root;

    private Authentication user(long id,String name,String... permissions){
        var principal=new CurrentUser(id,name,name,null,"hash",List.of(permissions));
        return new UsernamePasswordAuthenticationToken(principal,null,
            Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toList());
    }

    private void error(int status,org.junit.jupiter.api.function.Executable call){
        var ex=assertThrows(ResponseStatusException.class,call);
        assertEquals(status,ex.getStatusCode().value());
        assertTrue(ex.getReason().matches(".*[一-龥].*"));
    }

    @Test void authenticationAndBootstrap(){
        var service=mock(AuthService.class);
        var auth=new AuthController(service,"token");
        var request=new AuthController.BootstrapRequest("admin","管理员","long-password");
        error(403,()->auth.bootstrap(null,request));
        error(403,()->auth.bootstrap("wrong",request));
        error(401,()->auth.me(null));
        error(401,()->auth.logout(new UsernamePasswordAuthenticationToken("guest",null,List.of())));
        verifyNoInteractions(service);
        auth.bootstrap("token",request);
        verify(service).bootstrapAdmin("admin","管理员","long-password");
        auth.login(new AuthController.LoginRequest("staff","password"));
        verify(service).login("staff","password");
        assertEquals(Set.of("id","username","displayName","permissions"),auth.me(owner).keySet());
        auth.logout(owner);
        verify(service).logout((CurrentUser)owner.getPrincipal());
    }

    private void allowAdmin(){
        when(jdbc.queryForObject(startsWith("SELECT EXISTS"),eq(Boolean.class),eq(1L))).thenReturn(true);
    }

    private void account(long id,String name,String role){
        when(jdbc.queryForList(contains("WHERE i.id=?"),eq(id))).thenReturn(List.of(
            Map.of("username",name,"display_name",name,"role",role,"status","active")));
    }

    @Test void requiresActiveSuperAccountAndProtectsIt(){
        error(403,()->accounts.identities(user(3,"manager","identity:write")));
        error(403,()->accounts.identities(admin));
        allowAdmin();
        account(1,"admin","admin");
        error(400,()->accounts.update(1,Map.of("status","disabled"),admin));
        error(400,()->accounts.update(1,Map.of("role","manager"),admin));
        error(400,()->accounts.update(0,Map.of("role","manager"),admin));
        error(404,()->accounts.update(99,Map.of("role","manager"),admin));
        error(400,()->accounts.create(new AdminController.CreateIdentity("Admin","新用户","long-password","employee"),admin));
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }

    @Test void passwordResetValidatesBeforeWritesAndRevokesSessions(){
        allowAdmin();
        account(2,"staff","employee");
        for(Object invalid:Arrays.asList(null,123456789012L,"短密码","密".repeat(25))){
            error(400,()->accounts.update(2,Collections.singletonMap("password",invalid),admin));
        }
        verify(jdbc,never()).update(anyString(),any(Object[].class));
        when(jdbc.queryForObject(contains("WHERE code=?"),eq(Long.class),eq("employee"))).thenReturn(4L);
        when(encoder.encode("long-password")).thenReturn("encoded");
        accounts.update(2,Map.of("password","long-password"),admin);
        verify(jdbc).update(contains("password_hash=?"),eq("encoded"),eq(2L));
        verify(jdbc).update(contains("UPDATE erp_auth_session"),eq(2L));
    }

    @Test void uploadBoundaries(){
        var files=new FileController(jdbc,new PrivateFileStorage(root.toString()));
        error(400,()->files.upload(new MockMultipartFile("file",new byte[0]),owner));
        for(String name:List.of("/","..","a".repeat(241))){
            error(400,()->files.upload(new MockMultipartFile("file",name,"text/plain",new byte[]{65}),owner));
        }
        error(415,()->files.upload(new MockMultipartFile("file","a.txt",";",new byte[]{65}),owner));
        error(400,()->files.metadata(-1,owner));
        verifyNoInteractions(jdbc);
        error(404,()->files.metadata(9,owner));
    }

    @Test void uploadHidesStorageKeyAndRollbackRemovesFile() throws Exception {
        var storage=new PrivateFileStorage(root.toString());
        var files=new FileController(jdbc,storage);
        when(jdbc.queryForObject("SELECT lastval()",Long.class)).thenReturn(5L);
        when(jdbc.queryForList(contains("erp_file_object"),eq(5L)))
            .thenReturn(List.of(new HashMap<>(Map.of("id",5L,"storage_key","private"))));
        TransactionSynchronizationManager.initSynchronization();
        try {
            var result=files.upload(new MockMultipartFile("file","a.txt","text/plain",new byte[]{65}),owner);
            assertEquals(Map.of("id",5L),result);
            assertEquals(1,root.toFile().list().length);
            verify(jdbc).update(startsWith("INSERT INTO erp_file_object"),anyString(),eq("a.txt"),
                eq("text/plain"),eq(1L),anyString(),eq(2L));
            for(var sync:TransactionSynchronizationManager.getSynchronizations())
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            assertEquals(0,root.toFile().list().length);
        } finally { TransactionSynchronizationManager.clearSynchronization(); }
    }

    @Test void downloadRequiresOwnershipOrAuthorizedLink() throws Exception {
        var storage=new PrivateFileStorage(root.toString());
        var files=new FileController(jdbc,storage);
        byte[] data={65,66};
        var stored=storage.storeBytes(data,"资料.txt","text/plain");
        when(jdbc.queryForList(contains("erp_file_object"),eq(5L))).thenAnswer(invocation ->
            List.of(new HashMap<>(Map.of("id",5L,"uploaded_by",2L,"storage_key",stored.key(),
                "file_size",2L,"original_name","资料.txt","media_type","text/plain"))));
        var reader=user(3,"other","file:read","contract:read");
        error(404,()->files.download(5,reader,false));
        error(404,()->files.thumbnail(5,reader));
        error(400,()->files.thumbnail(5,owner));
        var response=files.download(5,owner,false);
        try(var in=response.getBody().getInputStream()){assertArrayEquals(data,in.readAllBytes());}
        when(jdbc.queryForObject(contains("erp_contract_file"),eq(Integer.class),eq(5L))).thenReturn(1);
        assertFalse(files.metadata(5,reader).containsKey("storage_key"));
        java.nio.file.Files.write(stored.path(),new byte[]{65});
        error(409,()->files.download(5,owner,false));
    }
}
