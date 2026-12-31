package top.aameow.erpnext.equipment;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.web.servlet.MockMvc;
import top.aameow.erpnext.config.SecurityConfig;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest({EquipmentController.class, PublicEquipmentController.class, EquipmentShortLinkController.class})
@Import(SecurityConfig.class)
class EquipmentControllerWebTest {
    private static final String ADMIN = "/api/equipment";
    private static final String SCAN = "/api/public/equipment/Abcd2345";
    private static final String AUTH = "Bearer " + "a".repeat(43);

    @Autowired MockMvc mvc;
    @MockBean JdbcTemplate jdbc;
    @MockBean EquipmentService service;
    @MockBean EquipmentStorageService storage;

    private void login(String... permissions) {
        when(jdbc.queryForList(contains("erp_auth_session"), anyString()))
            .thenReturn(List.of(Map.of("id", 1L, "username", "user", "display_name", "张三")));
        when(jdbc.query(contains("erp_role_permission"), org.mockito.ArgumentMatchers.<RowMapper<String>>any(), eq(1L)))
            .thenReturn(List.of(permissions));
    }

    @Test
    void managementRequiresWorkspaceRead() throws Exception {
        mvc.perform(get(ADMIN)).andExpect(status().isForbidden());
        login();
        mvc.perform(post(ADMIN + "/7/return").header("Authorization", AUTH)).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    void filtersAndOperatorReachManagementMethods() throws Exception {
        login("workspace:read");
        when(service.list("001", "泵", "AVAILABLE")).thenReturn(Map.of("items", List.of(Map.of("id", 7))));
        mvc.perform(get(ADMIN).header("Authorization", AUTH)
                .param("q", "001").param("type", "泵").param("status", "AVAILABLE"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(7));
        mvc.perform(post(ADMIN + "/7/borrow").header("Authorization", AUTH)
                .contentType(MediaType.APPLICATION_JSON).content("{\"holderName\":\"李四\"}"))
            .andExpect(status().isOk());
        verify(service).borrowById(7, "李四", null, "张三");
        mvc.perform(post(ADMIN + "/7/return").header("Authorization", AUTH)).andExpect(status().isOk());
        verify(service).returnById(7, null, "张三");
    }

    @Test
    void missingAndMalformedIds() throws Exception {
        login("workspace:read");
        when(service.logsById(99)).thenThrow(new org.springframework.web.server.ResponseStatusException(
            org.springframework.http.HttpStatus.NOT_FOUND, "设备不存在"));
        mvc.perform(get(ADMIN + "/bad/logs").header("Authorization", AUTH)).andExpect(status().isBadRequest());
        mvc.perform(get(ADMIN + "/99/logs").header("Authorization", AUTH)).andExpect(status().isNotFound());
    }

    @Test
    void blankCodesKeepServiceDefaultsButOverflowIsRejected() throws Exception {
        login("workspace:read");
        String json = "{\"equipmentCode\":\"  \",\"equipmentType\":\"泵\"}";
        mvc.perform(post(ADMIN).header("Authorization", AUTH).contentType(MediaType.APPLICATION_JSON).content(json))
            .andExpect(status().isOk());
        verify(service).create("  ", "泵", null, null);
        for (String digits : List.of("9223372036854775807", "99999999999999999999")) {
            mvc.perform(put(ADMIN + "/7").header("Authorization", AUTH).contentType(MediaType.APPLICATION_JSON)
                    .content(json.replace("  ", "ZJXFGJ-" + digits)))
                .andExpect(status().isBadRequest()).andExpect(status().reason("设备编号超出可用范围"));
        }
        verifyNoMoreInteractions(service);
    }

    @Test
    void publicScanUsesOnlyTokenOperations() throws Exception {
        when(service.getPublicByQrToken("Abcd2345")).thenReturn(Map.of("equipmentCode", "001"));
        mvc.perform(get(SCAN)).andExpect(status().isOk()).andExpect(jsonPath("$.equipmentCode").value("001"));
        mvc.perform(post(SCAN + "/borrow").contentType(MediaType.APPLICATION_JSON)
                .content("{\"holderName\":\"李四\",\"note\":\"外勤\"}")).andExpect(status().isOk());
        verify(service).borrowByQrToken("Abcd2345", "李四", "外勤");
        mvc.perform(post(SCAN + "/return")).andExpect(status().isOk());
        verify(service).returnByQrToken("Abcd2345", null);
    }

    @Test
    void invalidPublicInputCannotChangeState() throws Exception {
        mvc.perform(post(SCAN + "/borrow").contentType(MediaType.APPLICATION_JSON)
                .content("{\"holderName\":\"　 \"}"))
            .andExpect(status().isBadRequest()).andExpect(status().reason("请输入使用人姓名"));
        mvc.perform(post(SCAN + "/return").contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"a\\u0000b\"}"))
            .andExpect(status().isBadRequest()).andExpect(status().reason("输入内容不能包含空字符"));
        verifyNoInteractions(service);
    }

    @Test
    void shortLinksOnlyRedirectToLocalScanPage() throws Exception {
        mvc.perform(get("/e/Abcd2345")).andExpect(status().isFound())
            .andExpect(redirectedUrl("/next.html?e=Abcd2345"));
        for (String token : List.of("abc", "a".repeat(17), "abcd&url=evil", "<script>")) {
            mvc.perform(get("/e/{token}", token)).andExpect(status().isNotFound())
                .andExpect(header().doesNotExist("Location"));
        }
    }
}
