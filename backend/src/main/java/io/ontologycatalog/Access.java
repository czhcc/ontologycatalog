package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

// Read rules adapted from Unity Catalog KnowledgeReadFilter and PageFilterQuery.
record Access(
    String name,
    String role,
    long epoch,
    Map<String, Integer> domains,
    Set<String> assets,
    Set<String> tools) {
  static final ThreadLocal<Access> scope = new ThreadLocal<>();

  static class Denied extends RuntimeException {}

  static void check(boolean ok) {
    if (!ok) throw new Denied();
  }

  static Access me() {
    Access p = scope.get();
    check(p != null);
    return p;
  }

  boolean admin() {
    return role.equals("ADMIN");
  }

  boolean can(String d, int level) {
    return admin() || d != null && domains.getOrDefault(d, 0) >= level;
  }

  boolean table(String t) {
    return admin()
        || t == null
        || assets.contains(Postgres.code(t) + ":*")
        || assets.contains(t)
        || assets.contains(t.split("\\.")[0]);
  }

  boolean tool(String tool) {
    return admin() || tools.contains(tool);
  }

  void object(ObjectType o) {
    check(
        o.sources().stream().allMatch(s -> table(s.table()))
            && o.properties().stream().allMatch(p -> table(p.table())));
  }

  void edit(String d) {
    check(can(d, 2));
  }

  void read(String d) {
    check(can(d, 1));
  }
}

@Component
class Visibility {
  private final JdbcTemplate db;

  Visibility(JdbcTemplate db) {
    this.db = db;
  }

  Access load(String name) {
    if (name == null) return null;
    var users =
        db.query(
            "select role_name,epoch,level_no from oc_user join oc_user_role on"
                + " oc_user.username=oc_user_role.username join oc_role on name=role_name where"
                + " oc_user.username=? and enabled",
            (r, i) ->
                new Access(
                    name,
                    r.getString(1),
                    r.getLong(2),
                    new TreeMap<>(),
                    new TreeSet<>(),
                    new TreeSet<>()),
            name);
    if (users.isEmpty()) return null;
    Access a = users.getFirst();
    if (!a.admin()) {
      db.query(
          "select d.domain_id,least(g.level_no,r.level_no) from oc_domain_grant g join uc_domains d"
              + " on g.domain_id=d.id join oc_user_role u on g.username=u.username join oc_role r"
              + " on r.name=u.role_name where not d.draft and g.username=?",
          (org.springframework.jdbc.core.RowCallbackHandler)
              r -> a.domains().put(r.getString(1), r.getInt(2)),
          name);
      a.assets()
          .addAll(
              db.queryForList(
                  "select asset from oc_asset_grant where username=?", String.class, name));
      a.tools()
          .addAll(
              db.queryForList(
                  "select tool from oc_tool_grant where username=?", String.class, name));
    }
    return a;
  }

  boolean page(UUID id) {
    var a = Access.me();
    return id == null
        || a.admin()
        || db
            .queryForList(
                "select d.domain_id from uc_pages p join uc_domains d on d.id=p.domain_id where"
                    + " p.id=? and p.state='PUBLISHED'",
                String.class,
                id)
            .stream()
            .anyMatch(d -> a.can(d, 1));
  }

  Notes notesFor(Notes n) {
    if (n == null || Access.me().admin()) return n;
    return new Notes(
        n.description(),
        n.body(),
        n.owner(),
        n.synonyms(),
        n.refs().stream().filter(r -> Access.me().table(r.table()) && page(r.target())).toList(),
        n.axioms());
  }

  boolean permitted(String name) {
    return !external(name) || page(UUID.fromString(name.substring(1)));
  }

  // Keep the logical graph while suppressing restricted physical bindings.
  Model model(Model m) {
    Access a = Access.me();
    if (a.admin()) return m;
    var types =
        m.objects().stream()
            .map(
                o ->
                    new ObjectType(
                        o.name(),
                        o.label(),
                        o.key(),
                        o.title(),
                        o.sources().stream().filter(s -> a.table(s.table())).toList(),
                        o.properties().stream()
                            .map(
                                p ->
                                    new Property(
                                        p.name(),
                                        p.label(),
                                        p.type(),
                                        a.table(p.table()) ? p.table() : null,
                                        a.table(p.table()) ? p.column() : null,
                                        p.id(),
                                        notesFor(p.notes())))
                            .toList(),
                        o.id(),
                        notesFor(o.notes())))
            .toList();
    var links =
        m.links().stream()
            .filter(l -> permitted(l.from()) && permitted(l.to()))
            .map(
                l -> {
                  boolean show = a.table(l.table());
                  return new Link(
                      l.name(),
                      l.inverse(),
                      l.label(),
                      l.from(),
                      l.to(),
                      show ? l.method() : "LOGICAL",
                      l.cardinality(),
                      l.foreignProperty(),
                      show ? l.table() : null,
                      show ? l.sourceColumn() : null,
                      show ? l.targetColumn() : null,
                      l.backing(),
                      l.sourceLink(),
                      l.targetLink(),
                      l.id(),
                      notesFor(l.notes()));
                })
            .toList();
    return new Model(
        m.domain(),
        m.description(),
        types,
        links,
        m.subtitle(),
        m.tagKey(),
        m.iconName(),
        m.iconColor());
  }
}
