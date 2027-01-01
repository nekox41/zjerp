package top.aameow.erpnext.files;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.function.Executable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import top.aameow.erpnext.migration.*;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MigrationAndStorageEdgeCaseTest {
    @TempDir Path dir;
    private PrivateFileStorage storage;

    @BeforeEach void setup(){
        storage=new PrivateFileStorage(dir.resolve("new/files").toString());
    }

    private void error(int status,Executable action){
        var ex=assertThrows(ResponseStatusException.class,action);
        assertEquals(status,ex.getStatusCode().value());
        assertTrue(ex.getReason().matches(".*[一-龥].*"));
    }

    @Test void traversalCannotReadOrDelete(){
        var f=storage.storeBytes(new byte[]{65},"../a.txt","text/plain");
        for(String key:Arrays.asList(null,"..","../"+f.key(),"..\\"+f.key(),"/"+f.key(),
                "C:\\files\\"+f.key(),f.path().toString(),"a/../"+f.key())){
            error(404,()->storage.resolve(key));
            storage.deleteQuietly(key);
        }
        assertTrue(Files.exists(f.path()));
    }

    @Test void repeatUploadAndDelete()throws Exception{
        var input=new MockMultipartFile("file","C:\\fakepath\\a.txt","text/plain; charset=utf-8",new byte[]{65});
        var first=storage.store(input);
        var second=storage.store(input);
        assertEquals("a.txt",first.originalName());
        assertNotEquals(first.key(),second.key());
        assertEquals(first.sha256(),second.sha256());
        assertEquals("A",Files.readString(storage.resolve(first.key())));
        storage.deleteQuietly(first.key());
        storage.deleteQuietly(first.key());
        error(404,()->storage.resolve(first.key()));
        Files.write(second.path(),new byte[0]);
        error(404,()->storage.resolve(second.key()));
    }

    @Test void invalidUploadsLeaveNoPartialFile()throws Exception{
        error(400,()->storage.storeBytes(new byte[0],"/","text/plain"));
        error(415,()->storage.storeBytes(new byte[]{1},"/","image/png"));
        error(415,()->storage.storeBytes(new byte[]{1},"/",";"));
        byte[] data=new byte[9000];
        Arrays.fill(data,(byte)65);
        data[8999]=0;
        error(415,()->storage.store(new MockMultipartFile("file","/","text/plain",data)));
        error(400,()->storage.store(new MockMultipartFile("file","a","text/plain",new byte[]{65}){
            @Override public long getSize(){return 2;}
        }));
        try(var files=Files.list(storage.rootPath())){assertEquals(0,files.count());}
    }

    private byte[] image(String format)throws IOException{
        var out=new ByteArrayOutputStream();
        assertTrue(ImageIO.write(new BufferedImage(40,20,BufferedImage.TYPE_INT_RGB),format,out));
        return out.toByteArray();
    }

    @Test void invalidImages()throws Exception{
        error(400,()->PhotoEncoding.report(null,null));
        error(422,()->PhotoEncoding.thumbnail(null));
        error(422,()->PhotoEncoding.thumbnail(new byte[0]));
        error(422,()->PhotoEncoding.thumbnail(new byte[]{1,2,3}));
        error(422,()->PhotoEncoding.thumbnail(Arrays.copyOf(image("png"),32)));
        byte[] png=image("png");
        ByteBuffer.wrap(png).putInt(16,1000000).putInt(20,1);
        error(422,()->PhotoEncoding.thumbnail(png));
    }

    @Test void thumbnailIsJpeg()throws Exception{
        byte[] result=PhotoEncoding.thumbnail(image("png"));
        assertEquals(255,result[0]&255);
        assertEquals(216,result[1]&255);
        assertEquals(40,ImageIO.read(new ByteArrayInputStream(result)).getWidth());
    }

    @Test void exifRotationAndInvalidOffset()throws Exception{
        byte[] jpeg=image("jpeg");
        byte[] app=HexFormat.of().parseHex("ffe1002245786966000049492a0008000000010012010300010000000600000000000000");
        byte[] data=ByteBuffer.allocate(jpeg.length+app.length).put(jpeg,0,2).put(app).put(jpeg,2,jpeg.length-2).array();
        var result=PhotoEncoding.report(data,"print");
        assertEquals(6,result.orientation());
        assertEquals(20,result.width());
        assertEquals(40,result.height());
        Arrays.fill(data,16,20,(byte)255);
        assertEquals(1,PhotoEncoding.jpegOrientation(data));
    }

    private Authentication actor(long id){
        return UsernamePasswordAuthenticationToken.authenticated(
            new CurrentUser(id,"user","user",null,"",List.of("identity:write")),null,
            List.of(new SimpleGrantedAuthority("identity:write")));
    }

    private JdbcTemplate admin(){
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(),eq(Integer.class),anyLong())).thenReturn(1);
        return jdbc;
    }

    private LegacyInventoryController inventory(JdbcTemplate jdbc){
        return new LegacyInventoryController(jdbc,true,"","","","server");
    }

    @Test void requireAuthenticatedAdmin(){
        var jdbc=mock(JdbcTemplate.class);
        var sql=new SqlMigrationController(jdbc,null);
        var inv=inventory(jdbc);
        for(Authentication a:Arrays.asList(null,UsernamePasswordAuthenticationToken.authenticated("anonymous",null,List.of()),actor(3))){
            error(403,()->inv.runs(a));
            error(403,()->sql.analyze(null,true,true,true,true,true,a));
        }
    }

    @Test void dormantInventoryAndPreviewRestrictions(){
        var inv=inventory(admin());
        assertEquals("not_configured",inv.sourceStatus(actor(1)).get("state"));
        error(409,()->inv.scan(actor(1)));
        error(403,()->inv.preview(null,actor(1)));
        error(403,()->inv.preview("sys_user",actor(1)));
        error(409,()->inv.preview("project",actor(1)));
    }

    private MockMultipartFile upload(String name){
        return new MockMultipartFile("file",name,"text/plain","INSERT INTO `project` (`id`) VALUES (1);".getBytes());
    }

    @Test void sqlBoundaries(){
        var sql=new SqlMigrationController(admin(),null);
        for(var file:Arrays.asList(null,upload("dump.exe"),new MockMultipartFile("file","a.sql",null,new byte[0]),
                new MockMultipartFile("file","a.sql",null,new byte[]{1}))){
            error(400,()->sql.analyze(file,true,true,true,true,true,actor(1)));
        }
        var huge=new MockMultipartFile("file","a.sql",null,new byte[]{1}){
            @Override public long getSize(){return 104857601;}
        };
        error(413,()->sql.analyze(huge,true,true,true,true,true,actor(1)));
        error(400,()->sql.executeMultipart(null," ",null,true,true,true,true,true,actor(1)));
        error(409,()->sql.executeMultipart(upload("a.SQL"),null,"wrong",true,true,true,true,true,actor(1)));
    }

    @Test void onlyOwnerCanConsumeStaging(){
        var remapper=mock(LegacySqlRemapper.class);
        var sql=new SqlMigrationController(admin(),remapper);
        String id=(String)sql.analyze(upload("a.sql"),true,true,true,true,true,actor(1)).get("stagingId");
        error(410,()->sql.executeMultipart(null,id,null,true,true,true,true,true,actor(2)));
        error(409,()->sql.executeMultipart(null,id,"wrong",true,true,true,true,true,actor(1)));
        sql.executeMultipart(null,id,null,true,true,true,true,true,actor(1));
        verify(remapper).execute(any(),any(),eq(1L),eq("a.sql"));
        error(410,()->sql.executeMultipart(null,id,null,true,true,true,true,true,actor(1)));
    }

    @Test @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
    void postgresActiveAdminOnly(){
        String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        try(var ds=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true)){
            var jdbc=new JdbcTemplate(ds);
            jdbc.execute("CREATE TEMP TABLE erp_identity AS SELECT 1 AS id, 'active' AS status");
            jdbc.execute("CREATE TEMP TABLE erp_role AS SELECT 1 AS id, 'admin' AS code");
            jdbc.execute("CREATE TEMP TABLE erp_identity_role AS SELECT 1 AS identity_id, 1 AS role_id");
            assertEquals("postgres",inventory(jdbc).config(actor(1)).get("targetSchema"));
            jdbc.execute("UPDATE pg_temp.erp_identity SET status='disabled'");
            error(403,()->inventory(jdbc).config(actor(1)));
            error(403,()->new SqlMigrationController(jdbc,null).analyze(null,true,true,true,true,true,actor(1)));
        }
    }
}
