package com.kiwi.server.http;

import com.kiwi.server.dto.response.ApiResponse;
import com.kiwi.server.dto.response.UserSearchResponse;
import com.kiwi.server.exception.NotFoundException;
import com.kiwi.server.service.UserSearchResult;
import com.kiwi.server.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * User lookup routes.
 *
 * <ul>
 *   <li>{@code GET /api/users/search?username=<exact>}</li>
 * </ul>
 */
public final class UserServlet extends BaseServlet {
    private static final Logger logger = LoggerFactory.getLogger(UserServlet.class);
    private static final String SEARCH = "search";

    private final UserService userService;

    public UserServlet(UserService userService) {
        this.userService = Objects.requireNonNull(userService, "userService");
    }

    @Override
    protected void handleRequest(HttpServletRequest req, HttpServletResponse res)
            throws Exception {
        String path = req.getPathInfo();
        if (path == null || path.isEmpty() || "/".equals(path)) {
            throw new NotFoundException("Not found");
        }
        if (!("/" + SEARCH).equals(path)) {
            throw new NotFoundException("Not found");
        }

        requireMethod(req, "GET");
        UserSearchResult result = userService.searchByUsername(
                req.getParameter("username"));
        logger.debug("User search matched userId={}", result.getUserId());
        writeJson(res, 200, ApiResponse.ok(new UserSearchResponse(
                result.getUserId(), result.getUsername())));
    }
}
