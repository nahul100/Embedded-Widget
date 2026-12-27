package com.flyrank.platform.dashboard.leads;

public class LeadNotFoundException extends RuntimeException {

    public LeadNotFoundException() {
        super("Lead was not found");
    }
}
