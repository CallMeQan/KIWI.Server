package com.kiwi.server.model;

import java.time.Instant;

public class Profile {
    private long userId;
    private String displayName;
    private Long avatarBlobId;
    private Instant updatedAt;

    public Profile() {
    }

    public Profile(long userId) {
        this.userId = userId;
    }

    public long getUserId() {
        return userId;
    }

    public void setUserId(long userId) {
        this.userId = userId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public Long getAvatarBlobId() {
        return avatarBlobId;
    }

    public void setAvatarBlobId(Long avatarBlobId) {
        this.avatarBlobId = avatarBlobId;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
