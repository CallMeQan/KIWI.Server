package com.kiwi.server;

import com.kiwi.server.http.AuthFilter;
import com.kiwi.server.service.auth.AuthService;
import com.kiwi.server.service.auth.AuthServiceImpl;
import com.kiwi.server.service.auth.BCryptPasswordHasher;
import com.kiwi.server.service.auth.JwtTokenService;
import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;
import com.kiwi.server.dao.AuthSessionDao;
import com.kiwi.server.dao.AuthSessionDaoImpl;
import com.kiwi.server.dao.ConversationDao;
import com.kiwi.server.dao.ConversationDaoImpl;
import com.kiwi.server.dao.DeliveryTokenDao;
import com.kiwi.server.dao.DeliveryTokenDaoImpl;
import com.kiwi.server.dao.FileAttachmentDao;
import com.kiwi.server.dao.FileAttachmentDaoImpl;
import com.kiwi.server.dao.GroupInviteCodeDao;
import com.kiwi.server.dao.GroupInviteCodeDaoImpl;
import com.kiwi.server.dao.KeyBundleDao;
import com.kiwi.server.dao.KeyBundleDaoImpl;
import com.kiwi.server.dao.MessageDao;
import com.kiwi.server.dao.MessageDaoImpl;
import com.kiwi.server.dao.ProfileDao;
import com.kiwi.server.dao.ProfileDaoImpl;
import com.kiwi.server.dao.UserDao;
import com.kiwi.server.dao.UserDaoImpl;
import com.kiwi.server.service.delivery.DeliveryTokenService;
import com.kiwi.server.service.delivery.DeliveryTokenServiceImpl;
import com.kiwi.server.http.AuthServlet;
import com.kiwi.server.http.ConversationServlet;
import com.kiwi.server.http.FileServlet;
import com.kiwi.server.http.HealthServlet;
import com.kiwi.server.http.KeyBundleServlet;
import com.kiwi.server.http.MessageServlet;
import com.kiwi.server.http.NotFoundServlet;
import com.kiwi.server.http.SyncServlet;
import com.kiwi.server.http.UserServlet;
import com.kiwi.server.service.invite.GroupInviteService;
import com.kiwi.server.service.invite.GroupInviteServiceImpl;
import com.kiwi.server.service.ConversationService;
import com.kiwi.server.service.ConversationServiceImpl;
import com.kiwi.server.service.FileService;
import com.kiwi.server.service.FileServiceImpl;
import com.kiwi.server.service.KeyService;
import com.kiwi.server.service.KeyServiceImpl;
import com.kiwi.server.service.MessageService;
import com.kiwi.server.service.MessageServiceImpl;
import com.kiwi.server.service.UserService;
import com.kiwi.server.service.UserServiceImpl;
import com.kiwi.server.ws.WsServlet;
import com.kiwi.server.ws.WsSessionRegistry;
import jakarta.servlet.DispatcherType;
import org.eclipse.jetty.ee10.servlet.FilterHolder;
import org.eclipse.jetty.ee10.servlet.ServletContextHandler;
import org.eclipse.jetty.ee10.servlet.ServletHolder;
import org.eclipse.jetty.ee10.websocket.server.config.JettyWebSocketServletContainerInitializer;
import org.eclipse.jetty.server.Server;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.time.Duration;
import java.util.EnumSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Main {
    private static final Logger logger = LoggerFactory.getLogger(Main.class);
    private static final String JWT_ISSUER = "kiwi-server";

    private final AppConfig config;
    private final Database database;
    private final Server server;
    private final WsSessionRegistry wsSessionRegistry;

    public Main(AppConfig config) {
        this(config, new Database(config));
    }

    public Main(AppConfig config, Database database) {
        this.config = config;
        this.database = database;
        this.wsSessionRegistry = new WsSessionRegistry();

        try {
            Files.createDirectories(config.getUploadDir().resolve("files"));
            logger.info("Upload directory ready: {}", config.getUploadDir());
        } catch (IOException e) {
            throw new IllegalStateException("Could not create upload directory: "
                    + config.getUploadDir(), e);
        }

        this.server = new Server(config.getPort());

        // NOTE: To create new route, create new file in package http and inherit BaseServlet.java
        ServletContextHandler context = new ServletContextHandler("/");

        // DAO init
        UserDao userDao = new UserDaoImpl(database);
        ProfileDao profileDao = new ProfileDaoImpl(database);
        AuthSessionDao sessionDao = new AuthSessionDaoImpl(database);
        KeyBundleDao keyBundleDao = new KeyBundleDaoImpl(database);
        ConversationDao conversationDao = new ConversationDaoImpl(database);
        GroupInviteCodeDao groupInviteCodeDao = new GroupInviteCodeDaoImpl(database);
        MessageDao messageDao = new MessageDaoImpl(database);
        FileAttachmentDao fileAttachmentDao = new FileAttachmentDaoImpl(database);
        DeliveryTokenDao deliveryTokenDao = new DeliveryTokenDaoImpl(database);

        // Service init
        AuthServiceImpl authServiceImpl = new AuthServiceImpl(database, userDao,
                profileDao, keyBundleDao, sessionDao, new BCryptPasswordHasher(),
                new JwtTokenService(config.getJwtSecret(), JWT_ISSUER),
                config.getTokenTtlMinutes());
        authServiceImpl.setSessionListener(wsSessionRegistry);
        KeyService keyService = new KeyServiceImpl(keyBundleDao);
        UserService userService = new UserServiceImpl(userDao);
        ConversationService conversationService = new ConversationServiceImpl(
                database, conversationDao, userDao, groupInviteCodeDao, wsSessionRegistry);
        GroupInviteService groupInviteService = new GroupInviteServiceImpl(database,
                conversationDao, groupInviteCodeDao, wsSessionRegistry);
        MessageService messageService = new MessageServiceImpl(database,
                conversationDao, messageDao, wsSessionRegistry);
        FileService fileService = new FileServiceImpl(fileAttachmentDao,
                config.getUploadDir(), AppConfig.MAX_FILE_BYTES);
        DeliveryTokenService deliveryTokenService = new DeliveryTokenServiceImpl(
                deliveryTokenDao,
                Duration.ofMinutes(AppConfig.DELIVERY_TOKEN_TTL_MIN));

        context.addFilter(new FilterHolder(new AuthFilter(authServiceImpl)), "/api/*",
                EnumSet.of(DispatcherType.REQUEST));

        context.addServlet(new ServletHolder(new HealthServlet()), "/api/health");
        /*
        Auth:
        - POST /api/auth/register,
        - POST /api/auth/login,
        - POST /api/auth/logout,
        - GET /api/auth/me

        If user forget password = lost account forever, true E2EE server blind
         */
        context.addServlet(new ServletHolder(new AuthServlet(authServiceImpl)), "/api/auth/*");

        // Users: GET /api/users/search?username=<exact>
        context.addServlet(new ServletHolder(new UserServlet(userService)),
                "/api/users/*");

        // Conversations: direct/group create, list, get, owner metadata update.
        context.addServlet(new ServletHolder(new ConversationServlet(
                conversationService, groupInviteService)), "/api/conversations/*");

        // Messages: POST /api/messages, GET /api/messages/:conversationId
        context.addServlet(new ServletHolder(new MessageServlet(messageService)),
                "/api/messages/*");

        // Global sync stream: GET /api/sync?since=&limit=
        context.addServlet(new ServletHolder(new SyncServlet(messageService)),
                "/api/sync");

        // Key bundle: PUT /api/keys/bundle, GET /api/keys/bundle/:userId
        // Compatibility alias: GET /api/keys/:userId
        context.addServlet(new ServletHolder(new KeyBundleServlet(keyService)), "/api/keys/*");

        // Files: POST /api/files/token (JWT), POST /api/files (Delivery), GET /api/files/:fileId (JWT)
        context.addServlet(new ServletHolder(new FileServlet(fileService,
                deliveryTokenService, AppConfig.MAX_FILE_BYTES)), "/api/files/*");


        // WebSocket: authenticated realtime push. The upgrade filter handles
        // real upgrades; WsServlet answers plain HTTP with 426.
        WsServlet wsServlet = new WsServlet(authServiceImpl, messageService,
                wsSessionRegistry);
        context.addServlet(new ServletHolder(wsServlet), "/ws");
        JettyWebSocketServletContainerInitializer.configure(context,
                (servletContext, container) -> {
                    container.setIdleTimeout(Duration.ofSeconds(60));
                    container.setMaxTextMessageSize(1_048_576);
                    container.addMapping("/ws", wsServlet.creator());
                });

        // This handle Not Found for random path.
        context.addServlet(new ServletHolder(new NotFoundServlet()), "/*");

        server.setHandler(context);
        server.setStopAtShutdown(true);
        server.setStopTimeout(5_000L);
        logger.info("HTTP routes configured");
    }

    public void start() throws Exception {
        server.start();
        URI uri = server.getURI();
        logger.info("Server listening on {}", uri);
        logger.info("Database access configured");
    }

    public void join() throws InterruptedException {
        server.join();
    }

    public void stop() throws Exception {
        if (!server.isStopped()) {
            wsSessionRegistry.closeAll();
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
        logger.info("Starting KIWI server");

        AppConfig config;
        try {
            config = AppConfig.fromEnv();
        } catch (IllegalStateException | IllegalArgumentException e) {
            logger.error("{}", e.getMessage());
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
            logger.error("Server failed", e);
            System.exit(1);
        } finally {
            try {
                app.stop();
            } catch (Exception e) {
                logger.error("Failed to stop server cleanly", e);
            }
        }
    }
}
