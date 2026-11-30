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
            logger.info("Upload folder: {}", config.getUploadDir());
        } catch (IOException e) {
            throw new IllegalStateException("Error create upload folder: " + config.getUploadDir(), e);
        }

        this.server = new Server(config.getPort());

        ServletContextHandler context = new ServletContextHandler("/");

        // DAO - Data Access Object
        UserDao userDao = new UserDaoImpl(database);
        ProfileDao profileDao = new ProfileDaoImpl(database);
        AuthSessionDao sessionDao = new AuthSessionDaoImpl(database);
        KeyBundleDao keyBundleDao = new KeyBundleDaoImpl(database);
        ConversationDao conversationDao = new ConversationDaoImpl(database);
        GroupInviteCodeDao groupInviteCodeDao = new GroupInviteCodeDaoImpl(database);
        MessageDao messageDao = new MessageDaoImpl(database);
        FileAttachmentDao fileAttachmentDao = new FileAttachmentDaoImpl(database);
        DeliveryTokenDao deliveryTokenDao = new DeliveryTokenDaoImpl(database);

        // Auth service
        AuthServiceImpl authServiceImpl = new AuthServiceImpl(database, userDao, profileDao, keyBundleDao, sessionDao,
                new BCryptPasswordHasher(),
                new JwtTokenService(config.getJwtSecret(), JWT_ISSUER),
                config.getTokenTtlMinutes()
        );
        authServiceImpl.setSessionListener(wsSessionRegistry);
        context.addFilter(new FilterHolder(new AuthFilter(authServiceImpl)), "/api/*",
                EnumSet.of(DispatcherType.REQUEST));
        context.addServlet(new ServletHolder(new AuthServlet(authServiceImpl)), "/api/auth/*");

        // key service
        KeyService keyService = new KeyServiceImpl(keyBundleDao);
        context.addServlet(new ServletHolder(new KeyBundleServlet(keyService)), "/api/keys/*");

        // User service
        UserService userService = new UserServiceImpl(userDao);
        context.addServlet(new ServletHolder(new UserServlet(userService)), "/api/users/*");

        // conversation service
        ConversationService conversationService = new ConversationServiceImpl(
                database,
                conversationDao, userDao, groupInviteCodeDao,
                wsSessionRegistry
        );
        GroupInviteService groupInviteService = new GroupInviteServiceImpl(
                database,
                conversationDao, groupInviteCodeDao,
                wsSessionRegistry
        );
        context.addServlet(new ServletHolder(new ConversationServlet(
                conversationService, groupInviteService)
        ), "/api/conversations/*");

        // message service
        MessageService messageService = new MessageServiceImpl(database,
                conversationDao, messageDao, wsSessionRegistry);
        context.addServlet(new ServletHolder(new MessageServlet(messageService)), "/api/messages/*");
        context.addServlet(new ServletHolder(new SyncServlet(messageService)), "/api/sync");

        // file service
        FileService fileService = new FileServiceImpl(
                fileAttachmentDao, config.getUploadDir(),
                AppConfig.MAX_FILE_BYTES
        );
        DeliveryTokenService deliveryTokenService = new DeliveryTokenServiceImpl(
                deliveryTokenDao,
                Duration.ofMinutes(AppConfig.DELIVERY_TOKEN_TTL_MIN));
        context.addServlet(new ServletHolder(new FileServlet(
                fileService,deliveryTokenService,
                AppConfig.MAX_FILE_BYTES)
        ), "/api/files/*");

        // checking health by pinging to https://kiwi.vgushare.org/api/health
        context.addServlet(new ServletHolder(new HealthServlet()), "/api/health");

        // websocket stuff
        WsServlet wsServlet = new WsServlet(
                authServiceImpl, messageService,
                wsSessionRegistry
        );
        context.addServlet(new ServletHolder(wsServlet), "/ws");

        JettyWebSocketServletContainerInitializer.configure(context, (_, container) -> {
            container.setIdleTimeout(Duration.ofSeconds(60));
            container.setMaxTextMessageSize(1048576); // max text size is 1MB
            container.addMapping("/ws", wsServlet.creator());
        });

        context.addServlet(new ServletHolder(new NotFoundServlet()), "/*");

        server.setHandler(context);
        server.setStopAtShutdown(true);
        server.setStopTimeout(5000L);
        logger.info("HTTP routes initialized");
    }

    public void start() throws Exception {
        server.start();
        URI uri = server.getURI();
        logger.info("Server listening on {}", uri);
        logger.info("Database initialized");
    }

    public void join() throws InterruptedException {
        server.join();
    }

    public void stop() throws Exception {
        if (!server.isStopped()) {
            wsSessionRegistry.closeAll();
            server.stop();
            logger.info("Server stopped");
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
        logger.info("Starting server");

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
                logger.error("Error to stop server: ", e);
            }
        }
    }
}
