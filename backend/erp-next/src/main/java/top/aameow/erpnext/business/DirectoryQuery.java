package top.aameow.erpnext.business;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;

/** Only source-controlled SQL fragments enter this helper; user filters and limits are bound. */
record DirectoryQuery(String sql,String order,Object... args) {
    DirectoryQuery {
        for(Object arg:args) if(arg instanceof String text) checkText(text);
    }

    static void checkText(String text){
        if(text.indexOf('\0')>=0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"文本包含非法空字符");
    }

    static String keyword(String q){
        if(q==null)return "";
        checkText(q);
        return q.strip().replace("\\","\\\\").replace("%","\\%").replace("_","\\_");
    }

    List<Map<String,Object>> candidates(JdbcTemplate db) {
        return db.queryForList(sql+" ORDER BY "+order+" LIMIT 500",args);
    }
    Map<String,Object> page(JdbcTemplate db,int page,int pageSize) {
        if(page<1 || pageSize<1 || pageSize>100)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"页码必须为正整数，每页应为 1 至 100 条");
        long total=db.queryForObject("SELECT count(*) FROM ("+sql+") directory_rows",Long.class,args);
        long effective=Math.min(page,Math.max(1,(total+pageSize-1)/pageSize));
        List<Object> binds=new ArrayList<>(Arrays.asList(args));
        binds.add(pageSize); binds.add((effective-1)*pageSize);
        return Map.of("items",db.queryForList(sql+" ORDER BY "+order+" LIMIT ? OFFSET ?",binds.toArray()),
                      "page",effective,"pageSize",pageSize,"total",total);
    }
}
