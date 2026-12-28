package io.ontologycatalog;

import static io.ontologycatalog.Access.*;
import static io.ontologycatalog.Model.require;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/governance")
class Accounts implements ApplicationRunner {
  private final JdbcTemplate db;
  private final Visibility visibility;
  private final Identities ids;

  @Value("${oc.admin.username}")
  String initial;

  @Value("${oc.admin.password}")
  String password;

  Accounts(JdbcTemplate db, Visibility v, Identities ids) {
    this.db = db;
    visibility = v;
    this.ids = ids;
  }

  static String random() {
    byte[] b = new byte[32];
    new SecureRandom().nextBytes(b);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
  }

  static String digest(String value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  static String hash(String value, String salt) {
    require(value != null && !value.isBlank() && value.length() <= 256, "密码长度无效");
    try {
      var key =
          new PBEKeySpec(value.toCharArray(), salt.getBytes(StandardCharsets.UTF_8), 600000, 256);
      return salt
          + ":"
          + Base64.getEncoder()
              .encodeToString(
                  SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                      .generateSecret(key)
                      .getEncoded());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  boolean valid(String name, String value) {
    if (value == null || value.isBlank() || value.length() > 256) return false;
    String saved =
        db
            .queryForList(
                "select secret from oc_user where username=? and enabled", String.class, name)
            .stream()
            .findFirst()
            .orElse("unknown:invalid");
    return MessageDigest.isEqual(
        saved.getBytes(StandardCharsets.UTF_8),
        hash(value, saved.split(":")[0]).getBytes(StandardCharsets.UTF_8));
  }

  @Override
  @Transactional
  public void run(ApplicationArguments args) {
    ids.lock();
    if (db.queryForObject("select count(*) from oc_user", Integer.class) == 0) {
      require(!initial.isBlank(), "管理员账号不能为空");
      add(initial, "系统管理员", password, "ADMIN", true);
      db.update(
          "insert into oc_page_owner select distinct page_id,?,'MIGRATED' from oc_page_revision",
          initial);
    }
  }

  void add(String username, String label, String secret, String role, boolean enabled) {
    db.update(
        "insert into oc_user(username,display_name,secret,enabled) values(?,?,?,?)",
        username,
        label,
        hash(secret, random()),
        enabled);
    db.update("insert into oc_user_role values(?,?)", username, role);
  }

  void invalidate(String name) {
    db.update("update oc_user set epoch=epoch+1 where username=?", name);
    db.update("update oc_api_token set revoked=true where username=?", name);
  }

  record User(String username, String displayName, String role, String password, boolean enabled) {}

  @GetMapping("/users")
  List<Map<String, Object>> users() {
    check(me().admin());
    return db.queryForList(
        "select oc_user.username as username,display_name,role_name as role,enabled,last_login from"
            + " oc_user join oc_user_role on oc_user.username=oc_user_role.username order by"
            + " created_at");
  }

  @PostMapping("/users")
  @Transactional
  public void save(@RequestBody User u) {
    check(me().admin());
    ids.lock();
    require(
        u.username() != null
            && u.username().matches("[a-zA-Z0-9_.@-]{1,80}")
            && u.displayName() != null
            && !u.displayName().isBlank()
            && u.displayName().length() <= 128,
        "请填写账号与姓名");
    require(
        db.queryForObject("select count(*) from oc_role where name=?", Integer.class, u.role())
            == 1,
        "角色无效");
    boolean reset = u.password() != null && !u.password().isEmpty();
    if (reset) require(u.password().length() >= 8, "密码至少八位");
    if (db.queryForObject(
            "select count(*) from oc_user where username=?", Integer.class, u.username())
        == 0) {
      require(reset, "新用户必须填写密码");
      add(u.username(), u.displayName(), u.password(), u.role(), u.enabled());
    } else {
      require(!me().name().equals(u.username()), "禁止修改自身权限，请从个人设置修改密码");
      db.update(
          "update oc_user set display_name=?,enabled=? where username=?",
          u.displayName(),
          u.enabled(),
          u.username());
      db.update("update oc_user_role set role_name=? where username=?", u.role(), u.username());
      if (reset)
        db.update(
            "update oc_user set secret=? where username=?",
            hash(u.password(), random()),
            u.username());
      invalidate(u.username());
    }
    audit("USER " + u.username() + " " + u.role(), "OK");
  }

  record Password(String current, String password) {}

  @PostMapping("/password")
  @Transactional
  public void password(@RequestBody Password p) {
    ids.lock();
    String name = me().name();
    check(valid(name, p.current()));
    require(
        p.password() != null && p.password().length() >= 8 && !p.password().equals(p.current()),
        "请填写至少八位的新密码");
    db.update("update oc_user set secret=? where username=?", hash(p.password(), random()), name);
    invalidate(name);
  }

  // Domain managers delegate only membership in their own domains. They cannot grant a
  // new manager, edit peer managers or change schema / tool access.
  @GetMapping("/members/{domain}")
  List<Map<String, Object>> members(@PathVariable String domain) {
    check(me().can(domain, 4));
    return db.queryForList(
        """
select u.username,u.display_name,r.role_name,least(c.level_no,3) as ceiling,coalesce(g.level_no,0) as level_no
from oc_user u join oc_user_role r on r.username=u.username join oc_role c on c.name=r.role_name
left join oc_domain_grant g on g.username=u.username and g.domain_id=(select id from uc_domains where domain_id=?)
where r.role_name not in ('ADMIN','DOMAIN_MANAGER') and u.enabled order by u.username
""",
        domain);
  }

  record Member(String username, int level) {}

  @PutMapping("/members/{domain}")
  @Transactional
  public void member(@PathVariable String domain, @RequestBody Member change) {
    ids.lock();
    check(me().can(domain, 4));
    var row =
        members(domain).stream()
            .filter(m -> m.get("username").equals(change.username()))
            .findFirst()
            .orElseThrow(Catalog.Missing::new);
    check(change.level() >= 0 && change.level() <= ((Number) row.get("ceiling")).intValue());
    db.update(
        "delete from oc_domain_grant where username=? and domain_id=(select id from uc_domains"
            + " where domain_id=?)",
        change.username(),
        domain);
    if (change.level() > 0)
      require(
          db.update(
                  "insert into oc_domain_grant select ?,id,? from uc_domains where domain_id=?",
                  change.username(),
                  change.level(),
                  domain)
              == 1,
          "领域无效");
    audit("MEMBER " + domain + " " + change.username() + " " + change.level(), "OK");
  }

  record Grants(Map<String, Integer> domains, Set<String> assets, Set<String> tools) {}

  @GetMapping("/grants/{name}")
  Grants grants(@PathVariable String name) {
    check(me().admin());
    var domains = new TreeMap<String, Integer>();
    db.query(
        "select d.domain_id,g.level_no from oc_domain_grant g join uc_domains d on g.domain_id=d.id"
            + " where username=?",
        (org.springframework.jdbc.core.RowCallbackHandler)
            r -> domains.put(r.getString(1), r.getInt(2)),
        name);
    return new Grants(
        domains,
        new TreeSet<>(
            db.queryForList(
                "select asset from oc_asset_grant where username=?", String.class, name)),
        new TreeSet<>(
            db.queryForList(
                "select tool from oc_tool_grant where username=?", String.class, name)));
  }

  @PutMapping("/grants/{name}")
  @Transactional
  public void grant(@PathVariable String name, @RequestBody Grants g) {
    check(me().admin());
    ids.lock();
    require(
        db.queryForObject(
                "select count(*) from oc_user_role where username=? and role_name<>'ADMIN'",
                Integer.class,
                name)
            == 1,
        "请选择普通账号");
    db.update("delete from oc_domain_grant where username=?", name);
    db.update("delete from oc_asset_grant where username=?", name);
    db.update("delete from oc_tool_grant where username=?", name);
    g.domains()
        .forEach(
            (d, l) ->
                require(
                    l != null
                        && l >= 1
                        && l <= 4
                        && db.update(
                                "insert into oc_domain_grant select ?,id,? from uc_domains where"
                                    + " domain_id=?",
                                name,
                                l,
                                d)
                            == 1,
                    "领域或授权级别无效"));
    for (String asset : g.assets()) {
      require(asset != null && !asset.isBlank() && asset.length() <= 256, "资产无效");
      db.update("insert into oc_asset_grant values(?,?)", name, asset);
    }
    for (String tool : g.tools()) {
      require(OntologyTools.ALL.contains(tool), "工具无效");
      db.update("insert into oc_tool_grant values(?,?)", name, tool);
    }
    audit("GRANT " + name, "OK");
  }

  record Token(String username, String name, int days) {}

  @GetMapping("/tokens")
  List<Map<String, Object>> tokens() {
    return db.queryForList(
        "select id,username,name,created_at,expires_at,revoked from oc_api_token where ? or"
            + " username=? order by created_at desc",
        me().admin(),
        me().name());
  }

  @PostMapping("/tokens")
  @Transactional
  public Map<String, String> token(@RequestBody Token t) {
    check(me().admin() || me().name().equals(t.username()));
    ids.lock();
    require(
        visibility.load(t.username()) != null
            && t.days() > 0
            && t.days() <= 365
            && t.name() != null
            && !t.name().isBlank()
            && t.name().length() <= 100,
        "请选择有效账号，填写名称和 1 到 365 天有效期");
    String key = "oc_" + random();
    UUID id = UUID.randomUUID();
    db.update(
        "insert into oc_api_token(id,username,name,digest,expires_at) values(?,?,?,?,?)",
        id,
        t.username(),
        t.name(),
        digest(key),
        OffsetDateTime.now().plusDays(t.days()));
    audit("ISSUE " + t.username() + " " + id, "OK");
    return Map.of("token", key, "id", id.toString());
  }

  @DeleteMapping("/tokens/{id}")
  void revoke(@PathVariable UUID id) {
    check(
        db.update(
                "update oc_api_token set revoked=true where id=? and (? or username=?)",
                id,
                me().admin(),
                me().name())
            == 1);
  }

  void audit(String operation, String outcome) {
    db.update(
        "insert into oc_audit_log(id,actor,operation,outcome) values(?,?,?,?)",
        UUID.randomUUID(),
        me().name(),
        operation,
        outcome);
  }

  @GetMapping("/logs/{kind}")
  List<Map<String, Object>> logs(@PathVariable String kind) {
    check(me().admin());
    String table =
        switch (kind) {
          case "calls" -> "oc_mcp_call_log";
          case "audit" -> "oc_audit_log";
          case "feedback" -> "oc_knowledge_feedback";
          default -> throw new Catalog.Missing();
        };
    return db.queryForList("select * from " + table + " order by created_at desc limit 200");
  }
}
