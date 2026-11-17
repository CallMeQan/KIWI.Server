package com.kiwi.server.model;

/**
 * What a user is inside a conversation. An enum, so a role can only be one of these two
 * values (a typo such as "OWNR" no longer compiles). The database and the JSON API keep
 * using the text of {@link #name()}.
 */
public enum MemberRole {
    OWNER,
    MEMBER;

    /** True for the only role that may change a group. */
    public boolean canManageGroup() {
        return this == OWNER;
    }
}
