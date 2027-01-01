package top.aameow.erpnext.business;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.files.PrivateFileStorage;
import static org.junit.jupiter.api.Assertions.*;

class InspectionAndLegacyDocsTest {
    private static void status(int code,Executable action){
        assertEquals(code,assertThrows(ResponseStatusException.class,action).getStatusCode().value());
    }

    @Test void invalidTemplateFieldsFailBeforeStorage(){
        var api=new InspectionTemplateController(null,null);
        for(Object name:List.of("　",List.of("名称"),"a\0b","x".repeat(151))){
            status(400,()->api.createStarter(Map.of("name",name,"confirmed",true,"sections",List.of()),null));
        }
        status(400,()->api.create(Map.of("kind","system","name","模板","system","　","cleanConfirmed",true),null));
        status(400,()->api.create(Map.of("kind","base","name","模板","notes",42,"cleanConfirmed",true),null));
        status(400,()->api.create(Map.of("kind","base","name","模板","cleanConfirmed",true,"fileId",-1),null));
    }

    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
    void profileVersionsAndServiceConflicts()throws Exception{
        try(var f=new ProjectMultiServiceTest.Fixture(false)){
            f.db.update("INSERT INTO erp_project(project_no,name) VALUES('P','测试')");
            f.db.update("INSERT INTO erp_service_work_package(project_id,package_no,title) VALUES(1,'W','检测')");
            var mapper=new ObjectMapper();
            var api=new InspectionProfileController(f.db,mapper,new ReportDocxPhotoInserter());
            assertEquals(0,api.get(1).get("versionNo"));
            status(404,()->api.get(-1));
            status(404,()->api.version(1,1));
            status(400,()->api.save(1,new InspectionProfileController.SaveRequest(0,null),f.user));
            var invalid=mapper.readTree("{\"records\":[null]}");
            status(400,()->api.save(1,new InspectionProfileController.SaveRequest(0,invalid),f.user));
            var data=mapper.readTree("{\"records\":[{},{}]}");
            var req=new InspectionProfileController.SaveRequest(0,data);
            f.tx.executeWithoutResult(s->api.save(1,req,f.user));
            status(409,()->api.save(1,req,f.user));
            assertEquals(1,api.versions(1).size());
            assertEquals("2",mapper.valueToTree(api.version(1,1)).at("/content/records/1/sequence").asText());
            String type="fire_inspection";
            status(400,()->f.append.append(1,Map.of("serviceTypes",List.of(type,type)),f.user));
            status(409,()->f.append.append(1,Map.of("serviceTypes",List.of("other")),f.user));
            f.db.update("UPDATE erp_project SET status='completed' WHERE id=1");
            status(409,()->f.append.append(1,Map.of("serviceTypes",List.of(type)),f.user));
            assertEquals(1,f.count("erp_project_service_number"));
        }
    }

    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
    void archivePagination()throws Exception{
        try(var f=new ProjectMultiServiceTest.Fixture(false)){
            var api=new LegacyProjectDocumentController(f.db);
            status(400,()->api.list(1,-1,50));
            status(400,()->api.list(1,0,101));
            status(404,()->api.list(1,0,1));
            f.db.update("INSERT INTO erp_project(project_no,name) VALUES('P','测试')");
            f.db.update("""
                INSERT INTO erp_legacy_project_document(project_id,title,document_kind,source_namespace,source_table,source_key,original_created_at)
                VALUES(1,'报告','other','old','docs','1',CURRENT_TIMESTAMP),(1,'未注明日期','other','old','docs','2',NULL)
                """);
            var page=api.list(1,0,1);
            assertEquals(true,page.get("hasMore"));
            var rows=(List<?>)page.get("rows");
            assertEquals(1,rows.size());
            var first=(Map<?,?>)rows.get(0);
            assertEquals("报告",first.get("title"));
            assertEquals(List.of(),first.get("files"));
            assertEquals(false,api.list(1,1,1).get("hasMore"));
        }
    }

    @Test @EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
    void malformedTemplateAndVisibility(@TempDir Path root)throws Exception{
        try(var f=new ProjectMultiServiceTest.Fixture(false)){
            var storage=new PrivateFileStorage(root.toString());
            var api=new InspectionTemplateController(f.db,storage);
            var buf=new ByteArrayOutputStream();
            try(var zip=new ZipOutputStream(buf)){
                zip.putNextEntry(new ZipEntry("word/document.xml"));
                zip.write('<');
            }
            var file=storage.storeBytes(buf.toByteArray(),"bad.docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document");
            f.db.update("INSERT INTO erp_file_object(storage_key,original_name,media_type,byte_size,sha256,uploaded_by) VALUES(?,?,?,?,?,1)",
                file.key(),file.originalName(),file.mediaType(),file.size(),file.sha256());
            var body=Map.<String,Object>of("kind","base","name","测试","cleanConfirmed",true,"fileId",1);
            status(400,()->api.create(body,f.user));
            assertEquals(0,f.count("erp_inspection_template"));
            f.db.update("INSERT INTO erp_inspection_template(template_kind,template_name,revision_no,file_id,sha256,created_by) VALUES('base','测试',1,1,?,1)",file.sha256());
            status(400,()->api.active(1,Map.of("active","false"),f.user));
            assertEquals(1,api.list(f.user,false).size());
            api.active(1,Map.of("active",false),f.user);
            assertTrue(api.list(f.user,true).isEmpty());
            var admin=new TestingAuthenticationToken(f.user.getPrincipal(),null,"report:template:write");
            assertEquals(1,api.list(admin,true).size());
        }
    }
}
