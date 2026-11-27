package com.kiwi.server.model;

public enum MemberRole {
    OWNER,
    MEMBER;

    public boolean canManageGroup() {
        return this == OWNER;
    }
}
