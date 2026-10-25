package com.kiwi.server;

import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.http.AuthServlet;
import com.kiwi.server.http.HealthServlet;
import com.kiwi.server.http.KeyBundleServlet;
import com.kiwi.server.http.NotFoundServlet;
import org.eclipse.jetty.ee10.servlet.ServletContextHandler;
import org.eclipse.jetty.ee10.servlet.ServletHolder;
import org.eclipse.jetty.server.Server;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class Main {
    private static final Logger logger = Logger.getLogger(Main.class.getName());

    private final AppConfig config;
    private final Database database;
    private final Server server;

    public Main(AppConfig config) {
        this(config, new Database(config));
    }

    public Main(AppConfig config, Database database) {
        this.config = config;
        this.database = database;

        try {
            Files.createDirectories(config.getUploadDir());
        } catch (IOException e) {
            throw new IllegalStateException("Could not create upload directory: "
                    + config.getUploadDir(), e);
        }

        this.server = new Server(config.getPort());

        // NOTE: To create new route, create new file in package http and inherit BaseServlet.java
        ServletContextHandler context = new ServletContextHandler("/");
        context.addServlet(new ServletHolder(new HealthServlet()), "/api/health");

        // Key bundle: PUT /api/keys/bundle, GET /api/keys/{accountId}
        context.addServlet(new ServletHolder(new KeyBundleServlet(database)), "/api/keys/*");
        context.addServlet(new ServletHolder(new AuthServlet()), "/api/auth/*");
        context.addServlet(new ServletHolder(new NotFoundServlet()), "/*");

        server.setHandler(context);
        server.setStopAtShutdown(true);
        server.setStopTimeout(5_000L);
    }

    public void start() throws Exception {
        server.start();
        URI uri = server.getURI();
        logger.info("Server listening on " + uri);
        logger.info("Database ready for " + config.getDbUrl());
    }

    public void join() throws InterruptedException {
        server.join();
    }

    public void stop() throws Exception {
        if (!server.isStopped()) {
            server.stop();
            logger.info("KIWI server stopped");
        }
    }

    public int getPort() {
        URI uri = server.getURI();
        return uri == null ? config.getPort() : uri.getPort();
    }

    public Database getDatabase() {
        return database;
    }

    public static void main(String[] args) {
        AppConfig config;
        try {
            config = AppConfig.fromEnv();
        } catch (IllegalStateException | IllegalArgumentException e) {
            logger.log(Level.SEVERE, e.getMessage());
            System.exit(1);
            return;
        }

        Main app = new Main(config);
        try {
            app.start();
            app.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.info("Server interrupted");
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Server failed", e);
            System.exit(1);
        } finally {
            try {
                app.stop();
            } catch (Exception e) {
                logger.log(Level.SEVERE, "Failed to stop server cleanly", e);
            }
        }
    }
}
