package com.flyrank.platform.dashboard.leads;

import java.util.List;

public record LeadPage(
        List<LeadListItem> leads,
        int page,
        int size,
        long totalElements,
        int totalPages) {
}
