package com.kiwi.server.dto;

public final class HealthData {
    private final String status;

    public HealthData(String status) {
        this.status = status;
    }

    public String getStatus() {
        return status;
    }
}