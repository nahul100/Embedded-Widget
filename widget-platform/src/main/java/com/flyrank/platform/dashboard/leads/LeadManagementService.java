package com.flyrank.platform.dashboard.leads;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.service.TenantManagerAccessService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class LeadManagementService {

    private static final int EXPORT_BATCH_SIZE = 500;
    private static final String LEAD_SELECT = """
            SELECT s.id, s.submitted_at, s.status AS submission_status,
                   s.widget_id, w.name AS widget_name,
                   COALESCE(s.payload ->> 'name',
                            s.payload ->> 'displayName',
                            s.payload ->> 'fullName', '') AS customer_name,
                   COALESCE(s.payload ->> 'email', '') AS customer_email,
                   COALESCE(s.payload ->> 'phone',
                            s.payload ->> 'phoneNumber',
                            s.payload ->> 'phone_number',
                            s.payload ->> 'telephone',
                            s.payload ->> 'mobile',
                            '') AS customer_phone,
                   COALESCE(a.status, 'NOT_QUEUED') AS analysis_status,
                   a.analysis_result ->> 'category' AS category,
                   a.analysis_result ->> 'intent' AS intent,
                   a.analysis_result ->> 'summary' AS summary,
                   a.analysis_result ->> 'priority' AS priority,
                   COALESCE(s.payload ->> 'message', s.payload ->> 'details', '') AS enquiry_text,
                   s.payload::text AS payload_json
            FROM submissions s
            LEFT JOIN widgets w
                ON w.tenant_id = s.tenant_id AND w.id = s.widget_id
            LEFT JOIN lead_analysis a
                ON a.tenant_id = s.tenant_id AND a.submission_id = s.id
            """;

    private final TenantManagerAccessService accessService;
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final LeadFieldDisplayPolicy fieldDisplayPolicy;

    public LeadManagementService(
            TenantManagerAccessService accessService,
            NamedParameterJdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            LeadFieldDisplayPolicy fieldDisplayPolicy) {
        this.accessService = accessService;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.fieldDisplayPolicy = fieldDisplayPolicy;
    }

    @Transactional(readOnly = true)
    public LeadPage getLeads(
            UUID userId,
            HttpSession session,
            LeadFilters requestedFilters,
            int requestedPage,
            int requestedSize) {
        Tenant tenant = accessService.requireOwnerOrAdmin(userId, session);
        LeadFilters filters = requestedFilters.normalized();
        int page = Math.max(0, requestedPage);
        int size = requestedSize == 10 || requestedSize == 20
                || requestedSize == 50 || requestedSize == 100
                ? requestedSize : 20;

        MapSqlParameterSource parameters = LeadSql.parameters(tenant.getId(), filters);
        String where = LeadSql.where(filters);
        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM submissions s "
                        + "LEFT JOIN widgets w ON w.tenant_id = s.tenant_id AND w.id = s.widget_id "
                        + "LEFT JOIN lead_analysis a ON a.tenant_id = s.tenant_id AND a.submission_id = s.id "
                        + "WHERE " + where,
                parameters,
                Long.class);

        long offset = (long) page * size;
        parameters.addValue("limit", size).addValue("offset", offset);
        List<LeadListItem> leads = jdbcTemplate.query(
                LEAD_SELECT + " WHERE " + where
                        + " ORDER BY s.submitted_at " + filters.sort() + ", s.id "
                        + filters.sort() + " LIMIT :limit OFFSET :offset",
                parameters,
                leadRowMapper());
        long count = total == null ? 0 : total;
        int totalPages = count == 0 ? 0 : (int) Math.min(Integer.MAX_VALUE, (count + size - 1) / size);
        return new LeadPage(leads, page, size, count, totalPages);
    }

    @Transactional(readOnly = true)
    public LeadDetails getLead(UUID userId, HttpSession session, UUID submissionId) {
        Tenant tenant = accessService.requireOwnerOrAdmin(userId, session);
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("tenantId", tenant.getId())
                .addValue("submissionId", submissionId);
        LeadDetails lead = jdbcTemplate.query(
                        LEAD_SELECT + " WHERE s.tenant_id = :tenantId AND s.id = :submissionId",
                        parameters,
                        resultSet -> resultSet.next()
                                ? new LeadDetails(
                                        resultSet.getObject("id", UUID.class),
                                        resultSet.getObject("submitted_at", OffsetDateTime.class),
                                        resultSet.getString("submission_status"),
                                        resultSet.getObject("widget_id", UUID.class),
                                        resultSet.getString("widget_name"),
                                        resultSet.getString("customer_phone"),
                                        resultSet.getString("analysis_status"),
                                        resultSet.getString("category"),
                                        resultSet.getString("intent"),
                                        resultSet.getString("summary"),
                                        resultSet.getString("priority"),
                                        payloadFields(resultSet.getString("payload_json")))
                                : null);
        if (lead == null) {
            throw new LeadNotFoundException();
        }
        return lead;
    }

    @Transactional(readOnly = true)
    public List<WidgetOption> getWidgetOptions(UUID userId, HttpSession session) {
        Tenant tenant = accessService.requireOwnerOrAdmin(userId, session);
        return jdbcTemplate.query("""
                SELECT id, name
                FROM widgets
                WHERE tenant_id = :tenantId
                ORDER BY name
                """,
                new MapSqlParameterSource("tenantId", tenant.getId()),
                (resultSet, rowNumber) -> new WidgetOption(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getString("name")));
    }

    public StreamingResponseBody exportCsv(
            UUID userId,
            HttpSession session,
            LeadFilters requestedFilters) {
        Tenant tenant = accessService.requireOwnerOrAdmin(userId, session);
        LeadFilters filters = requestedFilters.normalized();
        return outputStream -> writeCsv(tenant.getId(), filters, outputStream);
    }

    private void writeCsv(UUID tenantId, LeadFilters filters, OutputStream outputStream) throws IOException {
        BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(outputStream, StandardCharsets.UTF_8));
        writer.write("submitted_at,submission_status,widget_name,customer_name,customer_email,customer_phone,analysis_status,category,intent,summary,priority,enquiry_text");
        writer.newLine();

        MapSqlParameterSource parameters = LeadSql.parameters(tenantId, filters);
        String where = LeadSql.where(filters);
        int offset = 0;
        while (true) {
            parameters.addValue("limit", EXPORT_BATCH_SIZE).addValue("offset", offset);
            List<LeadListItem> leads = jdbcTemplate.query(
                    LEAD_SELECT + " WHERE " + where
                            + " ORDER BY s.submitted_at " + filters.sort() + ", s.id "
                            + filters.sort() + " LIMIT :limit OFFSET :offset",
                    parameters,
                    leadRowMapper());
            for (LeadListItem lead : leads) {
                writer.write(csvRow(
                        lead.submittedAt(),
                        lead.submissionStatus(),
                        lead.widgetName(),
                        lead.customerName(),
                        lead.customerEmail(),
                        lead.customerPhone(),
                        lead.analysisStatus(),
                        lead.category(),
                        lead.intent(),
                        lead.summary(),
                        lead.priority(),
                        lead.enquiryText()));
            }
            if (leads.size() < EXPORT_BATCH_SIZE) {
                break;
            }
            offset += EXPORT_BATCH_SIZE;
        }
        writer.flush();
    }

    private RowMapper<LeadListItem> leadRowMapper() {
        return (resultSet, rowNumber) -> new LeadListItem(
                resultSet.getObject("id", UUID.class),
                resultSet.getObject("submitted_at", OffsetDateTime.class),
                resultSet.getString("submission_status"),
                resultSet.getObject("widget_id", UUID.class),
                resultSet.getString("widget_name"),
                resultSet.getString("customer_name"),
                resultSet.getString("customer_email"),
                resultSet.getString("customer_phone"),
                resultSet.getString("analysis_status"),
                resultSet.getString("category"),
                resultSet.getString("intent"),
                resultSet.getString("priority"),
                resultSet.getString("summary"),
                resultSet.getString("enquiry_text"));
    }

    private List<LeadField> payloadFields(String payloadJson) {
        try {
            JsonNode payload = objectMapper.readTree(payloadJson);
            List<LeadField> fields = new ArrayList<>();
            payload.properties().forEach(entry -> {
                if (fieldDisplayPolicy.isDisplayable(entry.getKey())
                        && entry.getValue().isValueNode()) {
                    JsonNode value = entry.getValue();
                    fields.add(new LeadField(
                            entry.getKey(),
                            value.asStringOpt().orElse("")));
                }
            });
            return List.copyOf(fields);
        } catch (Exception exception) {
            throw new IllegalStateException("Stored submission payload is invalid", exception);
        }
    }

    private String csvRow(Object... values) {
        StringBuilder row = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                row.append(',');
            }
            String value = values[i] == null ? "" : values[i].toString();
            row.append('"').append(csvSafe(value).replace("\"", "\"\"")).append('"');
        }
        return row.append(System.lineSeparator()).toString();
    }

    private String csvSafe(String value) {
        if (value.isEmpty()) {
            return value;
        }
        int index = 0;
        while (index < value.length()) {
            char character = value.charAt(index);
            int type = Character.getType(character);
            if (!Character.isWhitespace(character)
                    && !Character.isISOControl(character)
                    && type != Character.FORMAT) {
                break;
            }
            index++;
        }
        if (value.charAt(0) == '\t' || value.charAt(0) == '\r' || value.charAt(0) == '\n'
                || (index < value.length() && "=+-@".indexOf(value.charAt(index)) >= 0)) {
            return "'" + value;
        }
        return value;
    }
}
