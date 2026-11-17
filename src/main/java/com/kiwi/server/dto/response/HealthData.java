package com.kiwi.server.dto.response;

public final class HealthData {
    private final String status;

    public HealthData(String status) {
        this.status = status;
    }

    public String getStatus() {
        return status;
    }
}