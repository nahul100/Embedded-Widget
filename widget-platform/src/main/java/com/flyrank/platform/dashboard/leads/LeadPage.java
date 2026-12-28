package com.flyrank.platform.dashboard.leads;

import java.util.List;

public record LeadPage(
        List<LeadListItem> leads,
        int size,
        boolean hasPrevious,
        boolean hasNext,
        String previousCursor,
        String nextCursor) {
}
