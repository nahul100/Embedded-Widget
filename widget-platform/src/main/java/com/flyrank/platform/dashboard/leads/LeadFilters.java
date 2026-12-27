package com.flyrank.platform.dashboard.leads;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.flyrank.platform.ai.analysis.AnalysisStatus;
import com.flyrank.platform.submission.SubmissionStatus;

public record LeadFilters(
        String search,
        UUID widgetId,
        LocalDate fromDate,
        LocalDate toDate,
        String submissionStatus,
        String category,
        String priority,
        String analysisStatus,
        String sort) {

    private static final Set<String> SUBMISSION_STATUSES = Stream.of(SubmissionStatus.values())
            .map(status -> status.name().toLowerCase(Locale.ROOT))
            .collect(Collectors.toUnmodifiableSet());
    private static final Set<String> ANALYSIS_STATUSES = Stream.concat(
            Stream.of("NOT_QUEUED"),
            Stream.of(AnalysisStatus.values()).map(Enum::name))
            .collect(Collectors.toUnmodifiableSet());
    private static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH");

    public LeadFilters normalized() {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        LocalDate from = fromDate == null ? today.minusDays(29) : fromDate;
        LocalDate to = toDate == null ? today : toDate;
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("Start date must not be after end date");
        }
        if (from.getYear() < 1 || to.getYear() > 9999
                || ChronoUnit.DAYS.between(from, to) > 3660) {
            throw new IllegalArgumentException("Date range must not exceed ten years");
        }

        String normalizedSearch = search == null ? "" : search.strip();
        if (normalizedSearch.length() > 200) {
            throw new IllegalArgumentException("Search text must be 200 characters or fewer");
        }
        String normalizedCategory = category == null ? "" : category.strip();
        if (normalizedCategory.length() > 80) {
            throw new IllegalArgumentException("AI category must be 80 characters or fewer");
        }

        String normalizedSubmissionStatus = normalizeOptional(submissionStatus, false);
        if (!normalizedSubmissionStatus.isEmpty()
                && !SUBMISSION_STATUSES.contains(normalizedSubmissionStatus)) {
            throw new IllegalArgumentException("Submission status filter is invalid");
        }
        String normalizedPriority = normalizeOptional(priority, true);
        if (!normalizedPriority.isEmpty() && !PRIORITIES.contains(normalizedPriority)) {
            throw new IllegalArgumentException("AI priority filter is invalid");
        }
        String normalizedAnalysisStatus = normalizeOptional(analysisStatus, true);
        if (!normalizedAnalysisStatus.isEmpty()
                && !ANALYSIS_STATUSES.contains(normalizedAnalysisStatus)) {
            throw new IllegalArgumentException("AI analysis status filter is invalid");
        }
        String normalizedSort = normalizeOptional(sort, true);
        if (normalizedSort.isEmpty()) {
            normalizedSort = "DESC";
        }
        if (!normalizedSort.equals("ASC") && !normalizedSort.equals("DESC")) {
            throw new IllegalArgumentException("Sort order must be ASC or DESC");
        }

        return new LeadFilters(
                normalizedSearch,
                widgetId,
                from,
                to,
                normalizedSubmissionStatus,
                normalizedCategory,
                normalizedPriority,
                normalizedAnalysisStatus,
                normalizedSort);
    }

    private String normalizeOptional(String value, boolean uppercase) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String normalized = value.strip();
        return uppercase ? normalized.toUpperCase(Locale.ROOT) : normalized.toLowerCase(Locale.ROOT);
    }
}
