package io.ontologycatalog;

import static io.ontologycatalog.Model.require;
import static io.ontologycatalog.SemanticCompiler.*;

import jakarta.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

/** No database transaction or HTTP session is kept open during inference. */
@RestController
@RequestMapping("/api/domains/{domain}/generation/semantic")
class SemanticJobs {
  record Job(UUID id, String status, State state) {}

  record Summary(UUID id, String status, long started) {}

  private final SemanticCompiler compiler;
  private final Catalog catalog;
  private final Visibility users;
  private final JdbcTemplate db;
  private final ObjectMapper json;
  private final ExecutorService workers =
      new ThreadPoolExecutor(2, 2, 0L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(12));
  private final Map<UUID, Future<?>> active = new ConcurrentHashMap<>();

  SemanticJobs(
      SemanticCompiler c, Catalog catalog, Visibility users, JdbcTemplate db, ObjectMapper json) {
    compiler = c;
    this.catalog = catalog;
    this.users = users;
    this.db = db;
    this.json = json;
  }

  @PreDestroy
  void stop() {
    for (var run : active.keySet())
      db.update(
          "update oc_semantic_job set status='INTERRUPTED' where attempt=? and status='RUNNING'",
          run);
    workers.shutdownNow();
  }

  private String actor() {
    Access.check(Access.me().admin());
    return Access.me().name();
  }

  private Model baseline(String domain, long expected) {
    var v = catalog.load(domain, false, null);
    if (v.revision() != expected) throw new Catalog.Conflict();
    return v.model();
  }

  @PostMapping
  Job start(
      @PathVariable String domain, @RequestParam long expected, @RequestBody Options options) {
    String user = actor();
    baseline(domain, expected);
    var s = compiler.prepare(options, expected);
    s.stage = "等待执行";
    UUID id = UUID.randomUUID(), run = UUID.randomUUID();
    db.update(
        "insert into oc_semantic_job(id,domain_code,actor,started,status,attempt,heartbeat,payload)"
            + " values(?,?,?,?,'RUNNING',?,?,?)",
        id,
        domain,
        user,
        s.created,
        run,
        s.created,
        json.writeValueAsString(s));
    return launch(domain, id, run);
  }

  @GetMapping
  List<Summary> history(@PathVariable String domain) {
    String user = actor();
    return db.query(
        "select id,status,started from oc_semantic_job where actor=? and domain_code=? order by"
            + " started desc limit 20",
        (rs, i) -> new Summary(rs.getObject(1, UUID.class), rs.getString(2), rs.getLong(3)),
        user,
        domain);
  }

  @GetMapping("/{id}")
  Job get(@PathVariable String domain, @PathVariable UUID id) {
    var user = actor();
    // The maximum model timeout is ten minutes. Only reclaim abandoned leases.
    db.update(
        "update oc_semantic_job set status='INTERRUPTED' where actor=? and domain_code=? and id=?"
            + " and status='RUNNING' and heartbeat<?",
        user,
        domain,
        id,
        System.currentTimeMillis() - 900000);
    var result =
        db.query(
            "select status,payload from oc_semantic_job where actor=? and domain_code=? and id=?",
            (rs, i) -> new Job(id, rs.getString(1), json.readValue(rs.getString(2), State.class)),
            user,
            domain,
            id);
    if (result.isEmpty()) throw new Catalog.Missing();
    return result.getFirst();
  }

  @PostMapping("/{id}/cancel")
  Job cancel(@PathVariable String domain, @PathVariable UUID id) {
    String user = actor();
    var runs =
        db.queryForList(
            "select attempt from oc_semantic_job where actor=? and domain_code=? and id=? and"
                + " status='RUNNING'",
            UUID.class,
            user,
            domain,
            id);
    for (var run : runs)
      if (db.update(
              "update oc_semantic_job set status='CANCELLED' where attempt=? and status='RUNNING'",
              run)
          > 0) {
        var future = active.remove(run);
        if (future != null) future.cancel(true);
      }
    return get(domain, id);
  }

  @PostMapping("/{id}/retry")
  Job retry(@PathVariable String domain, @PathVariable UUID id) {
    Job job = get(domain, id);
    var state = job.state();
    require(!Set.of("RUNNING", "DONE").contains(job.status()), "当前任务不可重试");
    baseline(domain, state.revision);
    compiler.verify(state);
    UUID run = UUID.randomUUID();
    state.stage = "准备重试";
    state.warnings.clear();
    state.failures.clear();
    state.plans.clear();
    if (db.update(
            "update oc_semantic_job set attempt=?,status='RUNNING',heartbeat=?,payload=? where id=?"
                + " and status=?",
            run,
            System.currentTimeMillis(),
            json.writeValueAsString(state),
            id,
            job.status())
        != 1) throw new Catalog.Conflict();
    return launch(domain, id, run);
  }

  private Job launch(String domain, UUID id, UUID run) {
    var access = Access.me();
    var state = get(domain, id).state();
    FutureTask<Void> task =
        new FutureTask<>(
            () -> {
              try {
                execute(domain, run, state, access);
              } finally {
                active.remove(run);
                Access.scope.remove();
              }
              return null;
            });
    active.put(run, task);
    try {
      workers.execute(task);
    } catch (RejectedExecutionException busy) {
      active.remove(run);
      state.stage = "任务队列已满，请稍后重试";
      write(run, state, "FAILED");
    }
    return get(domain, id);
  }

  private void write(UUID run, State state, String status) {
    if (db.update(
            "update oc_semantic_job set status=?,heartbeat=?,payload=? where attempt=? and"
                + " status='RUNNING'",
            status,
            System.currentTimeMillis(),
            json.writeValueAsString(state),
            run)
        == 0) throw new CancellationException();
  }

  private void execute(String domain, UUID run, State s, Access access) {
    long start = System.nanoTime();
    long previous = s.elapsedMs;
    Runnable elapsed = () -> s.elapsedMs = previous + (System.nanoTime() - start) / 1000000;
    Runnable check =
        () -> {
          if (Thread.currentThread().isInterrupted()
              || db.update(
                      "update oc_semantic_job set heartbeat=? where attempt=? and status='RUNNING'",
                      System.currentTimeMillis(),
                      run)
                  == 0) throw new CancellationException();
          var a = users.load(access.name());
          Access.check(a != null && a.admin() && a.epoch() == access.epoch());
          Access.scope.set(a);
        };
    String status;
    try {
      check.run();
      Model base = baseline(domain, s.revision);
      compiler.compile(
          s,
          base,
          () -> {
            check.run();
            elapsed.run();
            write(run, s, "RUNNING");
          },
          check);
      baseline(domain, s.revision);
      status = s.failures.isEmpty() ? "DONE" : s.terms.isEmpty() ? "FAILED" : "PARTIAL";
      s.stage = s.failures.isEmpty() ? "编译完成" : "部分表未通过，请检查后重试";
    } catch (CancellationException ignored) {
      return;
    } catch (RuntimeException failure) {
      status = "FAILED";
      if (failure instanceof Catalog.Conflict) s.stage = "领域版本已变化，请重新编译";
      else if (failure instanceof IllegalArgumentException
          || failure instanceof OpenAiClient.Failure) s.stage = failure.getMessage();
      else if (failure instanceof Access.Denied) s.stage = "执行权限已失效";
      else s.stage = "编译中断，请检查数据源、模型及表结构";
    }
    elapsed.run();
    if (!Thread.currentThread().isInterrupted()) write(run, s, status);
  }
}
