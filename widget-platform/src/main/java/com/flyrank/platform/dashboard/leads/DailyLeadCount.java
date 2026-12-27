package com.flyrank.platform.dashboard.leads;

import java.time.LocalDate;

public record DailyLeadCount(LocalDate date, long count, double percentage) {
}
