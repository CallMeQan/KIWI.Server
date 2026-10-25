package com.kiwi.server;

import com.kiwi.server.config.AppConfig;
import com.kiwi.server.config.Database;

public class DatabaseConnectionTest {
    public static void main(String[] args) {
        AppConfig config = AppConfig.fromEnv();

        Database db = new Database(config);
        String version = db.withConnection(conn -> {
            try (var st = conn.createStatement();
                 var rs = st.executeQuery("SELECT version()")) {
                rs.next();
                return rs.getString(1);
            }
        });
        System.out.println("Connected: " + version);
    }
}
