package com.flyrank.platform.dashboard.leads;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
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
    private static final String LEAD_FROM = """
            FROM submissions s
            LEFT JOIN widgets w
                ON w.tenant_id = s.tenant_id AND w.id = s.widget_id
            LEFT JOIN lead_analysis a
                ON a.tenant_id = s.tenant_id AND a.submission_id = s.id
            """;

    private static final String LEAD_SELECT_COLUMNS = """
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
                   COALESCE(s.payload ->> 'message', s.payload ->> 'details', '') AS enquiry_text
            """;

    private static final String LEAD_SELECT = LEAD_SELECT_COLUMNS + LEAD_FROM;
    private static final String LEAD_DETAIL_SELECT = LEAD_SELECT_COLUMNS
            + ", s.payload::text AS payload_json\n" + LEAD_FROM;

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
            String cursorToken,
            int requestedSize) {
        Tenant tenant = accessService.requireOwnerOrAdmin(userId, session);
        LeadFilters filters = requestedFilters.normalized();
        int size = requestedSize == 10 || requestedSize == 20
                || requestedSize == 50 || requestedSize == 100
                ? requestedSize : 20;

        LeadCursor cursor = cursorToken == null || cursorToken.isBlank()
                ? null
                : LeadCursor.decode(cursorToken);
        boolean movingBackward = cursor != null
                && cursor.direction() == LeadCursor.Direction.BEFORE;
        List<LeadListItem> leads = new ArrayList<>(
                queryLeads(tenant.getId(), filters, size + 1, cursor));
        boolean hasExtra = leads.size() > size;
        if (hasExtra) {
            leads.remove(leads.size() - 1);
        }
        if (movingBackward) {
            Collections.reverse(leads);
        }

        boolean hasPrevious = movingBackward ? hasExtra : cursor != null;
        boolean hasNext = movingBackward ? cursor != null : hasExtra;
        String previousCursor = hasPrevious && !leads.isEmpty()
                ? cursorFor(leads.getFirst(), LeadCursor.Direction.BEFORE)
                : null;
        String nextCursor = hasNext && !leads.isEmpty()
                ? cursorFor(leads.getLast(), LeadCursor.Direction.AFTER)
                : null;
        return new LeadPage(
                leads, size, hasPrevious, hasNext, previousCursor, nextCursor);
    }

    private List<LeadListItem> queryLeads(
            UUID tenantId,
            LeadFilters filters,
            int limit,
            LeadCursor cursor) {
        MapSqlParameterSource parameters = LeadSql.parameters(tenantId, filters)
                .addValue("limit", limit);
        String where = LeadSql.where(filters);
        if (cursor != null) {
            boolean forward = cursor.direction() == LeadCursor.Direction.AFTER;
            boolean descending = filters.sort().equals("DESC");
            boolean cursorLessThan = descending == forward;
            where += " AND (s.submitted_at, s.id) "
                    + (cursorLessThan ? "<" : ">")
                    + " (:cursorSubmittedAt, :cursorId)";
            parameters.addValue("cursorSubmittedAt", cursor.submittedAt())
                    .addValue("cursorId", cursor.id());
        }

        boolean reverseQuery = cursor != null
                && cursor.direction() == LeadCursor.Direction.BEFORE;
        String order = reverseQuery
                ? (filters.sort().equals("DESC") ? "ASC" : "DESC")
                : filters.sort();
        return jdbcTemplate.query(
                LEAD_SELECT + " WHERE " + where
                        + " ORDER BY s.submitted_at " + order + ", s.id " + order
                        + " LIMIT :limit",
                parameters,
                leadRowMapper());
    }

    private String cursorFor(LeadListItem lead, LeadCursor.Direction direction) {
        return new LeadCursor(lead.submittedAt(), lead.id(), direction).encode();
    }

    @Transactional(readOnly = true)
    public LeadDetails getLead(UUID userId, HttpSession session, UUID submissionId) {
        Tenant tenant = accessService.requireOwnerOrAdmin(userId, session);
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("tenantId", tenant.getId())
                .addValue("submissionId", submissionId);
        LeadDetails lead = jdbcTemplate.query(
                        LEAD_DETAIL_SELECT + " WHERE s.tenant_id = :tenantId AND s.id = :submissionId",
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

        LeadCursor cursor = null;
        while (true) {
            List<LeadListItem> leads = queryLeads(
                    tenantId, filters, EXPORT_BATCH_SIZE, cursor);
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
            LeadListItem lastLead = leads.getLast();
            cursor = new LeadCursor(
                    lastLead.submittedAt(), lastLead.id(), LeadCursor.Direction.AFTER);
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
