package io.ontologycatalog;

import static io.ontologycatalog.Model.require;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;

@RestController
@RequestMapping("/api/session")
class Account {
  private final String username;
  private final byte[] password;
  private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();

  record Attempts(long until, int count) {}

  record Input(String username, String password) {}

  Account(
      @Value("${oc.admin.username}") String name, @Value("${oc.admin.password}") String secret) {
    require(!name.isBlank() && !secret.isBlank(), "管理员凭据不能为空");
    username = name;
    password = secret.getBytes(StandardCharsets.UTF_8);
  }

  @GetMapping
  Map<String, String> current(HttpServletRequest req) {
    var session = req.getSession(false);
    return Map.of(
        "username",
        session == null ? "" : java.util.Objects.toString(session.getAttribute("account"), ""));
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
    if (input.password() == null
        || !MessageDigest.isEqual(password, input.password().getBytes(StandardCharsets.UTF_8))
        || !username.equals(input.username()))
      return ResponseEntity.status(401).body(Map.of("message", "用户名或密码不正确"));
    attempts.remove(address);
    logout(req);
    req.getSession(true).setAttribute("account", username);
    return ResponseEntity.ok(current(req));
  }

  @DeleteMapping
  void logout(HttpServletRequest req) {
    var session = req.getSession(false);
    if (session != null) session.invalidate();
  }
}

@Component
class AccountFilter extends OncePerRequestFilter {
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
    // Non-simple writes require a custom header. No cross-origin preflight is allowed.
    if (!read
        && (!"1".equals(req.getHeader("X-OC-Request"))
            || "cross-site".equals(req.getHeader("Sec-Fetch-Site")))) {
      res.sendError(403);
      return;
    }
    if (!path.equals("/api/session")
        && (session == null || session.getAttribute("account") == null)) {
      res.setStatus(401);
      res.setContentType("application/json;charset=UTF-8");
      res.getWriter().write("{\"message\":\"请先登录\"}");
      return;
    }
    next.doFilter(req, res);
  }
}
