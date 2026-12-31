package top.aameow.erpnext.business;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import top.aameow.erpnext.files.PrivateFileStorage;
import top.aameow.erpnext.business.ProjectDeliveryController.Entry;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import top.aameow.erpnext.auth.CurrentUser;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="ERP_TEST_PG_PORT",matches="[0-9]+")
class ProjectMultiServiceTest {
    static final String JC="fire_inspection", PD="fire_assessment", PG="fire_evaluation", QT="other";
    static final String ROOT="../../erp-next/db/";
    static String fresh()throws Exception{return Files.readString(Path.of(ROOT+"schema.sql"));}
    static class Fixture implements AutoCloseable{
        final String url="jdbc:postgresql://127.0.0.1:"+System.getenv("ERP_TEST_PG_PORT")+"/postgres";
        final String name="multi_"+UUID.randomUUID().toString().replace("-","");
        final SingleConnectionDataSource ds=new SingleConnectionDataSource(url,System.getProperty("user.name"),"",true);
        final JdbcTemplate db=new JdbcTemplate(ds);
        final TransactionTemplate tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        final BusinessController business=new BusinessController(db);
        final ProjectServiceNumberController append=new ProjectServiceNumberController(db);
        final BusinessNumberReservationController pool=new BusinessNumberReservationController(db);
        final ProjectDeliveryController delivery=new ProjectDeliveryController(db,null);
        final TestingAuthenticationToken user=new TestingAuthenticationToken(new CurrentUser(1,"test","测试",null,"",List.of()),null,
            "project:read","project:write","contract:write","partner:read","report:read","report:write");
        Fixture(boolean old)throws Exception{
            db.execute("CREATE SCHEMA "+name);db.execute("SET search_path TO "+name);
            String sql=fresh();db.execute(old?sql.substring(0,sql.lastIndexOf("CREATE TABLE IF NOT EXISTS erp_project_service_number")):sql);
            db.execute("INSERT INTO erp_identity(username,password_hash,display_name) VALUES('test','unused','测试')");
        }
        String reserve(String t,String purpose){return tx.execute(s->pool.reserve(Map.of("serviceType",t,"purpose",purpose),user).get("id").toString());}
        Map<String,Object> create(Map<String,Object> b){return tx.execute(s->business.createProject(b,user));}
        void post(long p,String type){tx.executeWithoutResult(s->delivery.save(p,new ProjectDeliveryController.Entry(null,null,"报告","自填报告号","",type),null,null,user));}
        int count(String table){return db.queryForObject("SELECT count(*) FROM "+table,Integer.class);}
        public void close(){db.execute("DROP SCHEMA "+name+" CASCADE");ds.destroy();}
    }

    @Test void sharedDeliveryPhotos(@TempDir Path files)throws Exception{
        try(var f=new Fixture(false)){
            var numbers=Map.of(JC,f.reserve(JC,"project"),PD,f.reserve(PD,"project"));
            long id=(Long)f.create(Map.of("name","合并登记","serviceTypes",List.of(JC,PD),"numberReservationIds",numbers)).get("id");
            var api=new ProjectDeliveryController(f.db,new PrivateFileStorage(files.toString()));
            var user=new TestingAuthenticationToken(f.user.getPrincipal(),null,"file:upload","report:photo:write");
            var photo=new MockMultipartFile("photos","photo.jpg","image/jpeg",new byte[]{-1,-40,-1,0,1,2,3,4});
            var draft=new Entry(null,null,"报告","忽略","",null,List.of(PD,JC,PD),Map.of(PD,"自填"));
            assertEquals(403,assertThrows(ResponseStatusException.class,()->f.tx.execute(s->
                api.save(id,draft,List.of(photo),null,null,f.user))).getStatusCode().value());
            var invalid=new Entry(null,null,"报告","","",null,List.of(JC,PG),null);
            assertThrows(ResponseStatusException.class,()->f.tx.execute(s->api.save(id,invalid,null,null,null,user)));
            assertEquals(0,f.count("erp_project_delivery"));
            var result=f.tx.execute(s->api.save(id,draft,List.of(photo),null,null,user));
            var ids=f.db.queryForList("SELECT id FROM erp_project_delivery ORDER BY id",Long.class);
            assertEquals(ids,result.get("ids"));
            assertEquals(ids.get(0),result.get("id"));
            assertEquals(List.of(PD,JC),f.db.queryForList("SELECT service_type FROM erp_project_delivery ORDER BY id",String.class));
            assertEquals(List.of("自填",ProjectServiceNumbers.rows(f.db,id).get(0).get("project_no")),
                f.db.queryForList("SELECT report_no FROM erp_project_delivery ORDER BY id",String.class));
            assertEquals(1,f.count("erp_file_object"));
            try(var paths=Files.walk(files)){assertEquals(1,paths.filter(Files::isRegularFile).count());}
            assertEquals(ids,f.db.queryForList("SELECT delivery_id FROM erp_project_delivery_photo WHERE kind='delivery' ORDER BY delivery_id",Long.class));
            assertEquals("completed",f.business.project(id).get("status"));
            var edit=new Entry(ids.get(0),1,"报告","","",null,List.of(PD,JC),null);
            assertEquals(400,assertThrows(ResponseStatusException.class,()->f.tx.execute(s->
                api.save(id,edit,null,null,null,user))).getStatusCode().value());
        }
    }

    @Test void oneProjectEachCodeAndIndependentDeliveries()throws Exception{
        try(var f=new Fixture(false)){
            var numbers=Map.of(JC,f.reserve(JC,"project"),PD,f.reserve(PD,"project"));
            f.db.update("INSERT INTO erp_partner(name) VALUES('测试中间人')");
            var b=Map.<String,Object>of("name","一份项目","areaSqm","345.67","partnerId",1,"serviceTypes",List.of(JC,PD),"numberReservationIds",numbers);
            var p=f.create(b);long id=(Long)p.get("id");
            assertEquals(1,f.count("erp_project"));assertEquals("345.67",p.get("area_sqm").toString());assertEquals(1L,p.get("partner_id"));
            var codes=ProjectServiceNumbers.rows(f.db,id);
            assertEquals(List.of(JC,PD),codes.stream().map(x->x.get("service_type")).toList());
            assertTrue(codes.get(0).get("project_no").toString().matches("ZJXF[0-9]{6}JC[0-9]+"));
            assertTrue(codes.get(1).get("project_no").toString().matches("ZJXF[0-9]{6}PD[0-9]+"));
            assertEquals(1,f.business.projects(codes.get(1).get("project_no").toString(),"",PD,"maintenance","","",f.user).size());
            var bySecondary=f.business.projectsPage(codes.get(1).get("project_no").toString(),"",PD,"maintenance","","","","",f.user,1,1);
            assertEquals(1L,bySecondary.get("total"));assertEquals(1,((List<?>)bySecondary.get("items")).size());
            assertThrows(ResponseStatusException.class,()->f.create(b));assertEquals(1,f.count("erp_project"));
            assertThrows(ResponseStatusException.class,()->f.post(id,null));assertThrows(ResponseStatusException.class,()->f.post(id,PG));
            var single=new Entry(null,null,"报告","单项报告号","",null,List.of(JC),null);
            var saved=f.tx.execute(s->f.delivery.save(id,single,null,null,null,f.user));
            assertEquals(List.of(saved.get("id")),saved.get("ids"));
            assertEquals("单项报告号",f.delivery.list(id,f.user).get(0).get("report_no"));
            assertEquals("in_progress",f.business.project(id).get("status"));
            f.post(id,JC);
            assertEquals(1,f.business.projects("","",JC,"maintenance","registered","",f.user).size());
            assertEquals(0,f.business.projects("","",PD,"maintenance","registered","",f.user).size());
            var pending=f.business.projects("","",PD,"maintenance","unregistered","",f.user);
            assertEquals(1,pending.size());assertEquals(0L,pending.get(0).get("delivery_count"));
            assertEquals(1,f.business.projects("","","","maintenance","unregistered","",f.user).size());
            assertEquals(0,f.business.projects("","","","maintenance","registered","",f.user).size());
            assertEquals(1L,f.business.projectsPage("","",PD,"maintenance","unregistered","","","",f.user,1,20).get("total"));
            assertEquals(0L,f.business.projectsPage("","",PD,"maintenance","registered","","","",f.user,1,20).get("total"));
            assertEquals(1L,f.business.projectsPage("","","","maintenance","unregistered","","","",f.user,1,20).get("total"));
            var dated=""+f.db.queryForObject("SELECT registered_on FROM erp_project_delivery LIMIT 1",java.sql.Date.class);
            assertEquals(1,f.business.projects("","",JC,"maintenance","registered",dated,dated,"",f.user).size());
            assertEquals(0,f.business.projects("","",PD,"maintenance","",dated,dated,"",f.user).size());
            assertEquals(1L,f.business.projectsPage("","",JC,"maintenance","registered",dated,dated,"",f.user,1,20).get("total"));
            assertEquals(0L,f.business.projectsPage("","",PD,"maintenance","",dated,dated,"",f.user,1,20).get("total"));
            assertEquals("in_progress",f.business.project(id).get("status"));
            assertThrows(ResponseStatusException.class,()->f.tx.execute(s->f.business.updateProject(id,Map.of("status","completed"),f.user)));
            f.tx.execute(s->f.append.append(id,Map.of("serviceTypes",List.of(PG)),f.user));
            assertThrows(ResponseStatusException.class,()->f.tx.execute(s->f.append.append(id,Map.of("serviceTypes",List.of(PG)),f.user)));
            f.post(id,PD);assertEquals("in_progress",f.business.project(id).get("status"));
            f.post(id,PG);assertEquals("completed",f.business.project(id).get("status"));
            assertEquals(1,f.business.projects("","","","maintenance","registered","",f.user).size());
            assertEquals(0,f.business.projects("","","","maintenance","unregistered","",f.user).size());
            assertEquals(100,f.db.queryForObject("SELECT progress FROM erp_project",Integer.class));
            assertThrows(ResponseStatusException.class,()->f.tx.execute(s->f.append.append(id,Map.of("serviceTypes",List.of(QT)),f.user)));
        }
    }

    @Test void reservationsAllOrNothingAndNoCrossTypeReuse()throws Exception{
        try(var f=new Fixture(false)){
            var a=f.reserve(JC,"project");var b=f.reserve(PD,"project");
            f.tx.execute(s->f.pool.release(b,f.user));
            assertThrows(ResponseStatusException.class,()->f.create(Map.of("name","失败","serviceTypes",List.of(JC,PD),"numberReservationIds",Map.of(JC,a,PD,b))));
            assertEquals(0,f.count("erp_project"));assertEquals("reserved",f.db.queryForObject("SELECT status FROM erp_number_reservation WHERE reservation_id=?::uuid",String.class,a));
            assertThrows(ResponseStatusException.class,()->f.create(Map.of("name","失败","serviceTypes",List.of(JC,JC),"numberReservationIds",Map.of(JC,a))));
            assertThrows(ResponseStatusException.class,()->f.create(Map.of("name","失败","serviceTypes",List.of(JC,"maintenance"),"numberReservationIds",Map.of(JC,a))));
            assertThrows(ResponseStatusException.class,()->f.create(Map.of("name","失败","serviceTypes",List.of(PD),"numberReservationIds",Map.of(PD,a))));
            assertEquals(0,f.count("erp_project_service_number"));
        }
    }

    @Test void comprehensiveAutoGroupingRelinkingAndDeletion()throws Exception{
        try(var f=new Fixture(false)){
            var token=f.reserve("comprehensive","contract");
            var c=f.tx.execute(s->f.business.createContract(Map.of("title","综合业务","serviceTypes",List.of("maintenance",PD,JC,PG),"numberReservationId",token),f.user));
            long cid=(Long)c.get("id");
            assertEquals(2,f.count("erp_project"));assertEquals(4,f.count("erp_project_service_number"));
            var ids=f.tx.execute(s->ContractProjectCreation.createForContract(f.db,cid,1));assertEquals(2,ids.size());
            assertEquals(1,f.count("erp_maintenance_project"));assertEquals(2,f.count("erp_contract_project"));
            long tech=f.db.queryForObject("SELECT id FROM erp_project WHERE service_type<>'maintenance'",Long.class);
            assertEquals(3,ProjectServiceNumbers.rows(f.db,tech).size());assertEquals(2,((List<?>)f.business.contract(cid).get("projects")).size());
            assertThrows(ResponseStatusException.class,()->f.tx.execute(s->f.append.append(tech,Map.of("serviceTypes",List.of(QT)),f.user)));
            f.tx.executeWithoutResult(s->new ContractRemovalController(f.db).deleteProject(cid,tech,f.user));
            assertEquals(1,f.count("erp_project_service_number"));
            assertEquals(3,f.db.queryForObject("SELECT count(*) FROM erp_number_reservation WHERE purpose='project' AND status='released'",Integer.class));
        }
    }

    @Test void manualContractLinkAndAppendNeverReclassifyOrDuplicateIssuedNumbers()throws Exception{
        try(var f=new Fixture(false)){
            var link=new PartnerMaintenanceController(f.db);
            f.db.execute("INSERT INTO erp_contract(contract_no,title,service_type) VALUES('C-JC','检测','fire_inspection'),('C-MULTI','综合','comprehensive'),('C-PD','评定','fire_assessment')");
            f.db.execute("INSERT INTO erp_contract_service(contract_id,service_type) VALUES(2,'other'),(2,'fire_inspection'),(2,'fire_assessment')");
            long id=(Long)f.create(Map.of("name","综合服务","serviceTypes",List.of(QT,JC),"numberReservationIds",Map.of(QT,f.reserve(QT,"project"),JC,f.reserve(JC,"project")))).get("id");
            var before=ProjectServiceNumbers.rows(f.db,id);
            f.post(id,QT);
            for(long invalid:List.of(1L,3L)){
                assertThrows(ResponseStatusException.class,()->f.tx.execute(s->link.linkProject(invalid,Map.of("projectId",id),f.user)));
            }
            assertNull(f.business.project(id).get("contract_id"));
            f.tx.execute(s->link.linkProject(2,Map.of("projectId",id),f.user));
            assertEquals(before,ProjectServiceNumbers.rows(f.db,id));
            assertEquals(QT,f.business.project(id).get("service_type"));
            assertEquals(QT,f.delivery.list(id,f.user).get(0).get("service_type"));
            // Existing distinct historical project for the same contract is intentionally retained.
            f.db.execute("INSERT INTO erp_project(project_no,name,contract_id,service_type) VALUES('OLD-PD','独立评定',2,'fire_assessment')");
            long existing=f.db.queryForObject("SELECT id FROM erp_project WHERE project_no='OLD-PD'",Long.class);
            f.db.update("INSERT INTO erp_contract_project(contract_id,project_id,relation_type) VALUES(2,?,'service')",existing);
            int used=f.count("erp_number_reservation");
            assertThrows(ResponseStatusException.class,()->f.tx.execute(s->f.append.append(id,Map.of("serviceTypes",List.of(PD)),f.user)));
            assertEquals(used,f.count("erp_number_reservation"));
            assertEquals(before,ProjectServiceNumbers.rows(f.db,id));
            long other=(Long)f.create(Map.of("name","其他单项","serviceType",QT,"numberReservationId",f.reserve(QT,"project"))).get("id");
            var original=ProjectServiceNumbers.rows(f.db,other);
            assertThrows(ResponseStatusException.class,()->f.tx.execute(s->link.linkProject(1,Map.of("projectId",other),f.user)));
            assertThrows(ResponseStatusException.class,()->f.tx.execute(s->link.linkProject(2,Map.of("projectId",other),f.user)));
            assertEquals(original,ProjectServiceNumbers.rows(f.db,other));
            assertEquals(QT,f.business.project(other).get("service_type"));
            assertEquals(3,f.count("erp_project"));
        }
    }

    @Test void concurrentFinalDeliveriesFinishOnlyAfterBothCommit()throws Exception{
        try(var f=new Fixture(false)){
            var p=f.create(Map.of("name","并行交付","serviceTypes",List.of(JC,PD),"numberReservationIds",Map.of(JC,f.reserve(JC,"project"),PD,f.reserve(PD,"project"))));
            long id=(Long)p.get("id");
            var ds=new DriverManagerDataSource(f.url+"?currentSchema="+f.name,System.getProperty("user.name"),"");
            var db=new JdbcTemplate(ds); var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
            var delivery=new ProjectDeliveryController(db,null);var ready=new CountDownLatch(1);var release=new CountDownLatch(1);
            var pool=Executors.newFixedThreadPool(2);
            try{
                var first=pool.submit(()->tx.executeWithoutResult(s->{
                    delivery.save(id,new ProjectDeliveryController.Entry(null,null,"检测","","",JC),null,null,f.user);
                    assertEquals("in_progress",db.queryForObject("SELECT status FROM erp_project WHERE id=?",String.class,id));
                    ready.countDown();
                    try{assertTrue(release.await(8,TimeUnit.SECONDS));}catch(InterruptedException e){throw new IllegalStateException(e);}
                }));
                assertTrue(ready.await(8,TimeUnit.SECONDS));
                var second=pool.submit(()->tx.executeWithoutResult(s->delivery.save(id,new ProjectDeliveryController.Entry(null,null,"评定","","",PD),null,null,f.user)));
                release.countDown();first.get(10,TimeUnit.SECONDS);second.get(10,TimeUnit.SECONDS);
                assertEquals(2,f.count("erp_project_delivery"));assertEquals("completed",f.business.project(id).get("status"));
            }finally{release.countDown();pool.shutdownNow();}
        }
    }

    @Test void upgradePreservesHistoricalProjectsNumbersAndDeliveries()throws Exception{
        try(var f=new Fixture(true)){
            f.db.execute("INSERT INTO erp_project(name,service_type,project_no) VALUES('同一项目','fire_assessment','OLD-PD'),('同一项目','fire_inspection','OLD-JC')");
            f.db.execute("INSERT INTO erp_project_delivery(project_id,title,updated_by) VALUES(1,'历史报告',1)");
            String upgrade=Files.readString(Path.of(ROOT+"upgrade-project-service-numbers.sql"));f.db.execute(upgrade);f.db.execute(upgrade);
            assertEquals(2,f.count("erp_project"));assertEquals(2,f.count("erp_project_service_number"));
            assertEquals(List.of("OLD-PD","OLD-JC"),f.db.queryForList("SELECT project_no FROM erp_project_service_number ORDER BY project_id",String.class));
            assertEquals(PD,f.delivery.list(1,f.user).get(0).get("service_type"));
            assertEquals("planned",f.business.project(1).get("status"));
            f.post(2,null);assertEquals("completed",f.business.project(2).get("status"));
        }
    }
}
