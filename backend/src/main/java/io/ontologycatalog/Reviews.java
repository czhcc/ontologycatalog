package io.ontologycatalog;

import static io.ontologycatalog.Access.*;
import static io.ontologycatalog.Model.require;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/reviews")
class Reviews {
  private final Workspace pages;
  private final Catalog catalog;
  private final JdbcTemplate db;
  private final Identities ids;

  Reviews(Workspace pages, Catalog catalog, JdbcTemplate db, Identities ids) {
    this.pages = pages;
    this.catalog = catalog;
    this.db = db;
    this.ids = ids;
  }

  record Row(
      String domain,
      Workspace.Edition edition,
      String owner,
      String origin,
      java.time.OffsetDateTime created,
      String state,
      Workspace.Article published,
      List<Map<String, Object>> events) {}

  @GetMapping
  List<Row> list() {
    var rows = new ArrayList<Row>();
    for (var domain : catalog.domains()) {
      String d = domain.get("domain").toString();
      if (!me().can(d, 2)) continue;
      for (var e : pages.list(d, false)) {
        UUID id = e.page().id();
        if (!me().can(d, 3) && !pages.owns(id)) continue;
        var o = db.queryForMap("select username,origin from oc_page_owner where page_id=?", id);
        var events =
            db.queryForList(
                "select revision,state,actor,comment_text,created_at from oc_review where page_id=?"
                    + " order by created_at desc",
                id);
        if (e.published() && events.isEmpty()) continue;
        var prev =
            pages.history(d, id).stream()
                .filter(h -> h.published() && h.revision() < e.revision())
                .map(Workspace.Edition::page)
                .findFirst()
                .orElse(null);
        rows.add(
            new Row(
                d,
                e,
                (String) o.get("username"),
                (String) o.get("origin"),
                db.queryForObject(
                    "select min(created_at) from oc_page_revision where page_id=?",
                    java.time.OffsetDateTime.class,
                    id),
                e.published() ? "PUBLISHED" : pages.state(id, e.revision()),
                prev,
                events));
      }
    }
    return rows;
  }

  record Decision(String domain, long revision, String action, String comment) {}

  @PostMapping("/{id}")
  @Transactional
  public void decide(@PathVariable UUID id, @RequestBody Decision decision) {
    ids.lock();
    String d = decision.domain();
    me().edit(d);
    var latest = pages.history(d, id).stream().findFirst().orElseThrow(Catalog.Missing::new);
    if (latest.revision() != decision.revision() || latest.published())
      throw new Catalog.Conflict();
    String state = pages.state(id, decision.revision());
    var note = Objects.toString(decision.comment(), "").strip();
    require(note.length() <= 2000, "审核意见过长");
    var action = decision.action();
    if ("SUBMITTED".equals(action)) {
      require(state.equals("DRAFT"), "请修改退回稿再提交");
    } else {
      check(me().can(d, 3));
      require("SUBMITTED".equals(state), "需先提交审核");
      require(
          "PUBLISHED".equals(action) || "RETURNED".equals(action) && !note.isBlank(), "请填写退回原因");
      if ("PUBLISHED".equals(action)) {
        pages.save(d, latest.revision(), true, latest.page());
      }
    }
    db.update(
        "insert into oc_review(id,page_id,revision,state,actor,comment_text) values(?,?,?,?,?,?)",
        UUID.randomUUID(),
        id,
        latest.revision(),
        action,
        me().name(),
        note);
  }
}
