package com.kiwi.server.config;

import java.io.IOException;
import java.io.InputStream;
import java.util.logging.LogManager;

/**
 * Loads the console logging configuration from the classpath. Called once at
 * startup before any application work begins.
 */
public final class LoggingConfig {
    private static final String CONFIG_RESOURCE = "/logging.properties";

    private LoggingConfig() {
    }

    public static void configure() {
        try (InputStream in = LoggingConfig.class.getResourceAsStream(CONFIG_RESOURCE)) {
            if (in == null) {
                System.err.println("Logging configuration not found: " + CONFIG_RESOURCE);
                return;
            }
            LogManager.getLogManager().readConfiguration(in);
        } catch (IOException e) {
            System.err.println("Could not load logging configuration: " + e.getMessage());
        }
    }
}
