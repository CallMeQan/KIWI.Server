package com.callmeqan;

import com.callmeqan.http.AuthHandler;
import com.callmeqan.http.HealthHandler;
import com.callmeqan.http.HelloHandler;
import com.callmeqan.http.NotFoundHandler;
import com.callmeqan.repository.InMemoryUserRepository;
import com.callmeqan.repository.UserRepository;
import com.callmeqan.service.AuthService;
import com.callmeqan.websocket.WsEndpoint;
import org.eclipse.jetty.http.pathmap.PathSpec;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.handler.ContextHandler;
import org.eclipse.jetty.server.handler.PathMappingsHandler;
import org.eclipse.jetty.websocket.server.WebSocketUpgradeHandler;

import java.net.URI;
import java.util.logging.Level;
import java.util.logging.Logger;

public class KiwiServer {
    private static final Logger logger = Logger.getLogger(KiwiServer.class.getName());
    private static final int DEFAULT_PORT = 8080;

    private final Server server;
    private final int configuredPort;

    public KiwiServer(int port) {
        this.configuredPort = port;
        this.server = new Server(port);

        UserRepository userRepository = new InMemoryUserRepository();
        AuthService authService = new AuthService(userRepository);

        ContextHandler context = new ContextHandler("/");

        // WebSocket router
        WebSocketUpgradeHandler wsHandler = WebSocketUpgradeHandler.from(server, context, container ->
                container.addMapping("/ws", (req, resp, cb) -> new WsEndpoint()));

        // HTTP router
        PathMappingsHandler router = new PathMappingsHandler(false);
        router.addMapping(PathSpec.from("/hello"), new HelloHandler());
        router.addMapping(PathSpec.from("/api/health"), new HealthHandler());
        router.addMapping(PathSpec.from("/api/auth/*"), new AuthHandler(authService));
        router.addMapping(PathSpec.from("/*"), new NotFoundHandler());

        wsHandler.setHandler(router);
        context.setHandler(wsHandler);
        server.setHandler(context);
        server.setStopAtShutdown(true);
        server.setStopTimeout(5_000);
    }

    public void start() throws Exception {
        server.start();
        URI uri = server.getURI();
        logger.info("KIWI server listening on " + uri);
        logger.info("WebSocket endpoint: ws://localhost:" + uri.getPort() + "/ws");
    }

    public void join() throws InterruptedException {
        server.join();
    }

    public void stop() throws Exception {
        if (server.isStarted()) {
            server.stop();
            logger.info("KIWI server stopped");
        }
    }

    public int getPort() {
        return configuredPort;
    }

    public static void main(String[] args) {
        int port;
        try {
            port = resolvePort(args);
        } catch (IllegalArgumentException e) {
            logger.log(Level.SEVERE, e.getMessage());
            return;
        }

        KiwiServer app = new KiwiServer(port);
        try {
            app.start();
            app.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.info("Server interrupted");
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Server failed", e);
        } finally {
            try {
                app.stop();
            } catch (Exception e) {
                logger.log(Level.SEVERE, "Failed to stop server cleanly", e);
            }
        }
    }

    private static int resolvePort(String[] args) {
        String value = System.getenv("KIWI_PORT");
        for (String arg : args) {
            if (arg.startsWith("--port=")) {
                value = arg.substring("--port=".length());
            }
        }

        if (value == null || value.isBlank()) {
            return DEFAULT_PORT;
        }

        try {
            int port = Integer.parseInt(value);
            if (port < 0 || port > 65_535) {
                throw new IllegalArgumentException("Port must be between 0 and 65535: " + value);
            }
            return port;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid port: " + value, e);
        }
    }
}
