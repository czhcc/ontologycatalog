package io.ontologycatalog;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;

@RestController
@RequestMapping("/api/session")
class Account {

  private final Accounts accounts;
  private final Visibility visibility;
  private final org.springframework.jdbc.core.JdbcTemplate db;

  Account(Accounts accounts, Visibility visibility, org.springframework.jdbc.core.JdbcTemplate db) {
    this.accounts = accounts;
    this.visibility = visibility;
    this.db = db;
  }

  private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();

  record Attempts(long until, int count) {}

  record Input(String username, String password) {}

  @GetMapping
  Object current() {
    var a = Access.scope.get();
    return a == null
        ? Map.of("username", "")
        : Map.of(
            "username", a.name(), "role", a.role(), "domains", a.domains(), "admin", a.admin());
  }

  @PostMapping
  ResponseEntity<?> login(@RequestBody Input input, HttpServletRequest req) {
    long now = System.currentTimeMillis();
    attempts.entrySet().removeIf(e -> e.getValue().until() <= now);
    var address = req.getRemoteAddr();
    var trial =
        attempts.compute(
            address,
            (key, a) ->
                a == null ? new Attempts(now + 60000, 1) : new Attempts(a.until(), a.count() + 1));
    if (trial.count() > 10) return ResponseEntity.status(429).body(Map.of("message", "请稍后再试"));
    if (!accounts.valid(input.username(), input.password()))
      return ResponseEntity.status(401).body(Map.of("message", "用户名或密码不正确"));
    attempts.remove(address);
    logout(req);
    var actor = visibility.load(input.username());
    Access.check(actor != null);
    Access.scope.set(actor);
    req.getSession(true).setAttribute("account", actor.name());
    req.getSession().setAttribute("epoch", actor.epoch());
    db.update("update oc_user set last_login=current_timestamp where username=?", actor.name());
    return ResponseEntity.ok(current());
  }

  @DeleteMapping
  void logout(HttpServletRequest req) {
    var session = req.getSession(false);
    if (session != null) session.invalidate();
  }
}

@Component
class AccountFilter extends OncePerRequestFilter {
  private final Accounts accounts;
  private final Visibility visibility;
  private final org.springframework.jdbc.core.JdbcTemplate db;

  AccountFilter(
      Accounts accounts, Visibility visibility, org.springframework.jdbc.core.JdbcTemplate db) {
    this.accounts = accounts;
    this.visibility = visibility;
    this.db = db;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain next)
      throws IOException, ServletException {
    String path = req.getServletPath();
    res.setHeader("X-Content-Type-Options", "nosniff");
    res.setHeader("X-Frame-Options", "DENY");
    boolean read = req.getMethod().equals("GET") || req.getMethod().equals("HEAD");
    if (read
        && (path.equals("/")
            || path.equals("/index.html")
            || path.startsWith("/assets/")
            || path.equals("/example.json")
            || path.equals("/favicon.ico"))) {
      next.doFilter(req, res);
      return;
    }
    res.setHeader("Cache-Control", "no-store");
    var session = req.getSession(false);

    boolean rpc = path.equals("/api/mcp/ontology");
    String origin = req.getHeader("Origin");
    if (rpc && origin != null) {
      try {
        var uri = java.net.URI.create(origin);
        if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
            || uri.getHost() == null
            || !(uri.getHost().equalsIgnoreCase(req.getServerName())
                || java.util.Set.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost()))
            || uri.getRawUserInfo() != null
            || !uri.getRawPath().isEmpty()
            || uri.getRawQuery() != null
            || uri.getRawFragment() != null) {
          res.setStatus(403);
          return;
        }
      } catch (IllegalArgumentException e) {
        res.setStatus(403);
        return;
      }
    }
    String auth = req.getHeader("Authorization");
    boolean bearer = rpc && auth != null && auth.startsWith("Bearer ");
    if (!read
        && (!bearer && !"1".equals(req.getHeader("X-OC-Request"))
            || "cross-site".equals(req.getHeader("Sec-Fetch-Site")))) {
      res.setStatus(403);
      return;
    }
    String name = null;
    if (bearer) {
      name =
          db
              .queryForList(
                  "select username from oc_api_token where digest=? and not revoked and"
                      + " expires_at>current_timestamp",
                  String.class,
                  Accounts.digest(auth.substring(7)))
              .stream()
              .findFirst()
              .orElse(null);
    } else if (session != null && auth == null) name = (String) session.getAttribute("account");
    Access actor = visibility.load(name);
    if (actor != null
        && !bearer
        && !Long.valueOf(actor.epoch()).equals(session.getAttribute("epoch"))) actor = null;
    if (actor == null && !path.equals("/api/session")) {
      res.setStatus(401);
      res.setContentType("application/json;charset=UTF-8");
      res.getWriter().write("{\"message\":\"请先登录\"}");
      return;
    }
    Access.scope.set(actor);
    try {
      next.doFilter(req, res);
    } finally {
      try {
        if (Access.scope.get() != null && (!read || res.getStatus() == 403) && !rpc) {
          Object pattern =
              req.getAttribute(
                  org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
          accounts.audit(
              req.getMethod() + " " + String.valueOf(pattern), Integer.toString(res.getStatus()));
        }
      } finally {
        Access.scope.remove();
      }
    }
  }
}

@Component
class Boundaries implements org.springframework.web.servlet.config.annotation.WebMvcConfigurer {
  @Override
  public void addInterceptors(
      org.springframework.web.servlet.config.annotation.InterceptorRegistry registry) {
    registry
        .addInterceptor(
            new org.springframework.web.servlet.HandlerInterceptor() {
              @Override
              public boolean preHandle(
                  HttpServletRequest req, HttpServletResponse res, Object handler) {
                if (handler instanceof org.springframework.web.method.HandlerMethod h) {
                  var c = h.getBeanType();
                  if (c == Account.class) return true;
                  var a = Access.me();
                  if (!a.admin()) {
                    Access.check(
                        java.util.Set.of(
                                Accounts.class,
                                Api.class,
                                Workspace.class,
                                KnowledgeSearch.class,
                                PageSearch.class,
                                Reviews.class,
                                McpProtocol.class)
                            .contains(c));

                    if (c == Workspace.class)
                      Access.check(
                          !java.util.Set.of("deleteDomain", "tag", "untag")
                              .contains(h.getMethod().getName()));
                    if (c == Api.class) Access.check(!"validate".equals(h.getMethod().getName()));
                  }
                }
                return true;
              }
            })
        .addPathPatterns("/api/**");
  }
}
