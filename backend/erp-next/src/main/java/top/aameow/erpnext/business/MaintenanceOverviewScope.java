package top.aameow.erpnext.business;

import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Shared by the overview and its drill-down. p is the maintenance project; mc is the
 * unique current-period card, selected by the existing view (not a historical card). */
final class MaintenanceOverviewScope {
    private MaintenanceOverviewScope() {}
    static LocalDate today(){ return LocalDate.now(ZoneId.of("Asia/Shanghai")); }
    static final String CARD_JOIN=" LEFT JOIN erp_current_maintenance_card mc ON mc.project_id=p.id ";
    static final String ACTIVE="p.status NOT IN ('completed','cancelled') AND p.planned_start <= CAST(? AS date) AND (p.planned_end IS NULL OR p.planned_end >= CAST(? AS date))";
    static final String PENDING="mc.id IS NOT NULL AND mc.sent IS FALSE", MISSING="mc.id IS NULL", MAILED="mc.sent IS TRUE";
    static boolean activeOnly(String key){return switch(key){case "active","active_pending_mail","active_missing","active_mailed"->true;default->false;};}
    static String filter(String key){
        return switch(key){
            case "all"->"";
            case "not_generated"->" AND "+MISSING;
            case "generated"->" AND mc.id IS NOT NULL";
            case "mailed"->" AND "+MAILED;
            case "active"->" AND "+ACTIVE;
            case "active_pending_mail"->" AND "+ACTIVE+" AND "+PENDING;
            case "active_missing"->" AND "+ACTIVE+" AND "+MISSING;
            case "active_mailed"->" AND "+ACTIVE+" AND "+MAILED;
            default->throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"维保卡筛选状态无效");
        };
    }
}
