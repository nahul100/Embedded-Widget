package com.flyrank.platform.membership;

import jakarta.persistence.EnumeratedValue;

public enum MembershipRole {
    OWNER("owner"),
    ADMIN("admin"),
    MEMBER("member");

    @EnumeratedValue
    private final String databaseValue;

    MembershipRole(String databaseValue) {
        this.databaseValue = databaseValue;
    }
}
