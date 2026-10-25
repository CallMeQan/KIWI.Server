package com.kiwi.server.http;

import com.kiwi.server.config.Database;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

public class KeyBundleServlet extends BaseServlet{
    private final Database database;
    public KeyBundleServlet(Database database) {
        super();
        this.database = database;
    }

    /**
     * @param req
     * @param res
     * @throws Exception
     */
    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res) throws Exception {
        String path = req.getPathInfo();
        // resolve /api/bundle
        if (req.getMethod().equals("PUT") && path.equals("bundle")){
            // TODO: Check the key valid? Then add to database and return
            /*

             */
        }else if(req.getMethod().equals("GET") && path != null && path.length() > 1){
            // TODO: return request user's public key
            // Ex: Alice give GET method to get Bob public key, she call /api/{bob-uuid} then database return the public key
        }else{
            res.sendError(405);
        }
    }
}
