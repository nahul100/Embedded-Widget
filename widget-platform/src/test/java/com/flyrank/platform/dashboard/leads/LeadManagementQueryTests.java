package com.flyrank.platform.dashboard.leads;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.service.TenantManagerAccessService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;

@Tag("unit")
class LeadManagementQueryTests {

    @Test
    void leadListQueryKeepsTenantScopeWithoutSelectingWholePayload() {
        TenantManagerAccessService accessService = mock(TenantManagerAccessService.class);
        NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
        Tenant tenant = mock(Tenant.class);
        UUID tenantId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        when(tenant.getId()).thenReturn(tenantId);
        when(accessService.requireOwnerOrAdmin(eq(userId), any(HttpSession.class))).thenReturn(tenant);
        when(jdbcTemplate.query(
                anyString(),
                any(MapSqlParameterSource.class),
                ArgumentMatchers.<RowMapper<LeadListItem>>any()))
                .thenReturn(List.of());

        LeadManagementService service = new LeadManagementService(
                accessService, jdbcTemplate, null, mock(LeadFieldDisplayPolicy.class));
        service.getLeads(
                userId,
                mock(HttpSession.class),
                new LeadFilters(
                        "", null, LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 2),
                        "", "", "", "", "DESC"),
                null,
                20);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).query(
                sql.capture(),
                any(MapSqlParameterSource.class),
                ArgumentMatchers.<RowMapper<LeadListItem>>any());
        assertThat(sql.getValue())
                .contains("s.tenant_id = :tenantId")
                .contains("ORDER BY s.submitted_at DESC, s.id DESC")
                .doesNotContain("s.payload::text AS payload_json");
    }
}
