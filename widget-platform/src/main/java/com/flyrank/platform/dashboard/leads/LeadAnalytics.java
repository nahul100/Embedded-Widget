package com.flyrank.platform.dashboard.leads;

import java.time.LocalDate;
import java.util.List;

public record LeadAnalytics(
        LocalDate fromDate,
        LocalDate toDate,
        long totalSubmissions,
        long newSubmissions,
        List<ChartSlice> submissionStatuses,
        List<DailyLeadCount> dailyLeads,
        List<ChartSlice> widgetLeads,
        List<ChartSlice> aiPriorities,
        List<ChartSlice> aiCategories,
        double analysisCompletionRate,
        double analysisFailureRate,
        long aiPendingCount,
        long aiProcessingCount,
        long aiSkippedCount) {
}
