package io.ontologycatalog;

import static io.ontologycatalog.Connectors.*;
import static io.ontologycatalog.Model.*;

import jakarta.persistence.EntityManager;
import java.security.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.hibernate.Session;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

// Adapted from Unity Catalog SyncRepository, SyncRunRows and MergeRequestParser
// (Apache-2.0). One transaction per merge, with per-source locking on H2 and PG.
@Service
class SyncRepository {
  private final KnowledgeSources sources;
  private final Connectors connectors;
  private final JdbcTemplate db;
  private final ObjectMapper json;
  private final KnowledgeIndexRepository index;
  private final EntityManager em;
  private final double share;
  private final Duration budget;

  SyncRepository(
      KnowledgeSources sources,
      Connectors connectors,
      JdbcTemplate db,
      ObjectMapper json,
      KnowledgeIndexRepository index,
      EntityManager em,
      @Value("${oc.sync.fail-safe-share:0.75}") double share,
      @Value("${oc.sync.merge-budget:PT8S}") Duration budget) {
    this.sources = sources;
    this.connectors = connectors;
    this.db = db;
    this.json = json;
    this.index = index;
    this.em = em;
    require(share >= 0 && share <= 1 && !budget.isNegative() && !budget.isZero(), "同步配置错误");
    this.share = share;
    this.budget = budget;
  }

  record Run(
      UUID id,
      UUID sourceId,
      String source,
      long runId,
      String state,
      Instant started,
      Instant finished,
      long created,
      long replaced,
      long unchanged,
      long stale,
      long failed,
      long dropped,
      long pendingDrop,
      String message) {}

  record Outcome(String externalId, String outcome, String message) {}

  private record Key(UUID record, String hash, Instant updated, long seen, String outcome) {}

  private static final String QUERY =
      """
select r.*,s.display_name from uc_knowledge_sync_runs r join uc_knowledge_sources s on s.id=r.source_id
""";

  private static Instant time(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  private static String state(java.sql.ResultSet row) throws java.sql.SQLException {
    var state = row.getString("state");
    var activity = row.getTimestamp("last_merge_time");
    if (activity == null) activity = row.getTimestamp("create_time");
    return "RUNNING".equals(state)
            && activity.toInstant().isBefore(Instant.now().minus(Duration.ofHours(24)))
        ? "EXPIRED"
        : state;
  }

  private List<Run> read(String where, Object... params) {
    return db.query(
        QUERY + where,
        (r, i) ->
            new Run(
                r.getObject("id", UUID.class),
                r.getObject("source_id", UUID.class),
                r.getString("display_name"),
                r.getLong("run_id"),
                state(r),
                time(r.getTimestamp("create_time")),
                time(r.getTimestamp("finish_time")),
                r.getLong("created_count"),
                r.getLong("replaced_count"),
                r.getLong("unchanged_count"),
                r.getLong("stale_count"),
                r.getLong("failed_count"),
                r.getLong("dropped_count"),
                r.getLong("pending_drop"),
                r.getString("message")),
        params);
  }

  List<Run> list() {
    return read(" order by r.create_time desc limit 500");
  }

  List<Outcome> errors(UUID id) {
    return db.query(
        "select external_id,outcome,reason from oc_sync_errors where run_uuid=? order by"
            + " external_id",
        (r, i) -> new Outcome(r.getString(1), r.getString(2), r.getString(3)),
        id);
  }

  private Run run(UUID source, long number) {
    return read(" where r.source_id=? and r.run_id=?", source, number).stream()
        .findFirst()
        .orElseThrow(Catalog.Missing::new);
  }

  private void expire(UUID source) {
    db.update(
        "update uc_knowledge_sync_runs set state='EXPIRED',finish_time=current_timestamp where"
            + " source_id=? and state='RUNNING' and coalesce(last_merge_time,create_time)<?",
        source,
        Timestamp.from(Instant.now().minus(Duration.ofHours(24))));
  }

  private Run active(UUID source, long number) {
    sources.lock(source);
    expire(source);
    var current = run(source, number);
    if (!"RUNNING".equals(current.state())) throw new Catalog.Conflict();
    return current;
  }

  @Transactional
  public Run start(UUID source, long expected) {
    var s = sources.lock(source);
    require(s.enabled(), "知识源已停用");
    if ("POSTGRES_METADATA".equals(s.kind())) connectors.fields(s);
    if (s.revision() != expected) throw new Catalog.Conflict();
    expire(source);
    db.update(
        "update uc_knowledge_sync_runs set state='SUPERSEDED',finish_time=current_timestamp where"
            + " source_id=? and state='RUNNING'",
        source);
    long n =
        db.queryForObject(
            "select coalesce(max(run_id),0)+1 from uc_knowledge_sync_runs where source_id=?",
            Long.class,
            source);
    db.update(
        """
insert into uc_knowledge_sync_runs(id,source_id,run_id,state,created_count,replaced_count,unchanged_count,failed_count,dropped_count,create_time)
values(?,?,?,'RUNNING',0,0,0,0,0,current_timestamp)
""",
        UUID.randomUUID(),
        source,
        n);
    return run(source, n);
  }

  private String hash(Item item) {
    var value =
        new Item(
            item.externalId(),
            item.title(),
            item.body(),
            item.synonyms(),
            item.tables(),
            item.url(),
            null,
            item.column());
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(value)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private Key key(UUID source, String external) {
    return db
        .query(
            "select record_id,content_hash,source_update_time,last_seen_run_id,last_outcome from"
                + " uc_knowledge_sync_keys where source_id=? and external_id=?",
            (r, i) ->
                new Key(
                    r.getObject(1, UUID.class),
                    r.getString(2),
                    time(r.getTimestamp(3)),
                    r.getLong(4),
                    r.getString(5)),
            source,
            external)
        .stream()
        .findFirst()
        .orElse(null);
  }

  private String store(Run run, Item item) {
    UUID source = run.sourceId();
    String external = item.externalId();
    var previous = key(source, external);
    var updated =
        item.updated() == null
            ? null
            : item.updated().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    String hash = hash(item);
    UUID id = previous == null ? UUID.randomUUID() : previous.record();
    String outcome;
    if (previous != null
        && updated != null
        && previous.updated() != null
        && updated.isBefore(previous.updated())) {
      updated = previous.updated();
      hash = previous.hash();
      outcome = "STALE";
    } else if (previous != null && hash.equals(previous.hash())) {
      if (updated == null) updated = previous.updated();
      if (updated != null)
        db.update(
            "update uc_snippets set source_update_time=? where id=?", Timestamp.from(updated), id);
      outcome = "UNCHANGED";
    } else {
      outcome = previous == null ? "CREATED" : "REPLACED";
      if (previous != null) {
        db.update("delete from uc_snippets where id=?", id);
        id = UUID.randomUUID();
      }
      db.update(
          """
insert into uc_snippets(id,source_id,external_id,body,synonyms_json,content_hash,source_update_time,create_time,display_name)
values(?,?,?,?,?,?,?,current_timestamp,?)
""",
          id,
          source,
          external,
          item.body(),
          json.writeValueAsString(item.synonyms()),
          hash,
          updated == null ? null : Timestamp.from(updated),
          item.title());
      int pos = 0;
      for (var link : item.links())
        db.update(
            """
insert into uc_snippet_asset_links(id,snippet_id,position,category,asset_type,asset_url,table_name,column_name)
values(?,?,?,?,?,?,?,?)
""",
            UUID.randomUUID(),
            id,
            pos++,
            link.category(),
            link.table() == null ? "EXTERNAL_URL" : "POSTGRES_TABLE",
            link.url(),
            link.table(),
            link.table() == null ? null : item.column());
      index.indexSnippet(em.unwrap(Session.class), id, item);
    }
    String effective = outcome;
    if (previous != null
        && previous.seen() == run.runId()
        && Set.of("UNCHANGED", "STALE").contains(outcome)) effective = previous.outcome();
    if (previous == null)
      db.update(
          """
insert into uc_knowledge_sync_keys(id,source_id,external_id,record_type,record_id,content_hash,source_update_time,last_seen_run_id,last_outcome)
 values(?,?,?,'SNIPPET',?,?,?,?,?)
""",
          UUID.randomUUID(),
          source,
          external,
          id,
          hash,
          updated == null ? null : Timestamp.from(updated),
          run.runId(),
          effective);
    else
      db.update(
          """
update uc_knowledge_sync_keys set record_id=?,content_hash=?,source_update_time=?,last_seen_run_id=?,last_outcome=?
where source_id=? and external_id=?
""",
          id,
          hash,
          updated == null ? null : Timestamp.from(updated),
          run.runId(),
          effective,
          source,
          external);
    return outcome;
  }

  private void counts(Run run) {
    var counts = new HashMap<String, Long>();
    db.query(
        "select last_outcome,count(*) from uc_knowledge_sync_keys where source_id=? and"
            + " last_seen_run_id=? group by last_outcome",
        (org.springframework.jdbc.core.RowCallbackHandler)
            r -> counts.put(r.getString(1), r.getLong(2)),
        run.sourceId(),
        run.runId());
    db.update(
        """
update uc_knowledge_sync_runs set created_count=?,replaced_count=?,unchanged_count=?,stale_count=?,
failed_count=(select count(*) from oc_sync_errors where run_uuid=?),last_merge_time=current_timestamp where id=?
""",
        counts.getOrDefault("CREATED", 0L),
        counts.getOrDefault("REPLACED", 0L),
        counts.getOrDefault("UNCHANGED", 0L),
        counts.getOrDefault("STALE", 0L),
        run.id(),
        run.id());
  }

  @Transactional(noRollbackFor = Catalog.Conflict.class)
  public List<Outcome> merge(UUID source, long number, List<Item> items) {
    require(items != null && !items.isEmpty() && items.size() <= 1000, "单批提交 1 至 1000 条");
    Run run = active(source, number);
    var fields =
        items.stream().anyMatch(i -> i != null && i.tables() != null && !i.tables().isEmpty())
            ? connectors.fields(sources.get(source))
            : Map.<String, Set<String>>of();
    long deadline = System.nanoTime() + budget.toNanos();
    var results = new ArrayList<Outcome>();
    var seen = new HashSet<String>();
    for (var item : items) {
      String external = item == null ? null : item.externalId();
      if (external == null || external.length() > 512 || external.contains("\0")) external = "";
      db.update(
          "delete from oc_sync_errors where run_uuid=? and external_id=?", run.id(), external);
      String outcome = "NOT_ATTEMPTED", message = "达到单批时间预算，请重试";
      if (results.isEmpty() || System.nanoTime() < deadline) {
        Item clean = null;
        try {
          require(item != null, "记录为空");
          require(seen.add(external), "批次内外部标识重复");
          clean = item.normalized(fields);
        } catch (IllegalArgumentException e) {
          outcome = "FAILED";
          message = e.getMessage();
        }
        if (clean != null) {
          outcome = store(run, clean);
          message = null;
        }
      }
      if (message != null) {
        message = message.substring(0, Math.min(message.length(), 512)).replace("\0", "");
        db.update(
            "insert into oc_sync_errors values(?,?,?,?,?)",
            UUID.randomUUID(),
            run.id(),
            external,
            outcome,
            message);
      }
      results.add(new Outcome(external, outcome, message));
    }
    counts(run);
    return results;
  }

  @Transactional(noRollbackFor = Catalog.Conflict.class)
  public Run finish(UUID source, long number, boolean force, boolean abort) {
    var r = active(source, number);
    long keys =
        db.queryForObject(
            "select count(*) from uc_knowledge_sync_keys where source_id=?", Long.class, source);
    long drop =
        db.queryForObject(
            "select count(*) from uc_knowledge_sync_keys where source_id=? and last_seen_run_id<?",
            Long.class,
            source,
            number);
    String state = "FINISHED", message = null;
    if (abort) {
      state = "CANCELLED";
      message = "已停止，保留已提交批次";
    } else if (r.failed() > 0) {
      state = "FAILED";
      message = "仍有错误或未处理记录，未执行删除";
    } else if (keys == drop || (!force && drop > 10 && drop > share * keys)) {
      state = "FAILED_SAFE";
      message = keys == drop ? "空同步受保护，未删除记录" : "预计移除 " + drop + " / " + keys + " 条，请核对后重新发起同步";
    } else {
      db.update(
          """
            delete from uc_snippets where source_id=? and id in
            (select record_id from uc_knowledge_sync_keys where source_id=? and last_seen_run_id<?)
          """,
          source,
          source,
          number);
      db.update(
          "delete from uc_knowledge_sync_keys where source_id=? and last_seen_run_id<?",
          source,
          number);
    }
    db.update(
        "update uc_knowledge_sync_runs set"
            + " state=?,message=?,finish_time=current_timestamp,dropped_count=?,pending_drop=?"
            + " where id=?",
        state,
        message,
        state.equals("FINISHED") ? drop : 0,
        state.equals("FINISHED") ? 0 : drop,
        r.id());
    return run(source, number);
  }
}
