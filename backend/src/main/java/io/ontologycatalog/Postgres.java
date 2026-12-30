package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import jakarta.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Stable catalog facade. Only unqualified paths route to the legacy reader. */
@Component
final class Postgres implements FieldCatalog {
  private final Map<String, Slot> slots = new TreeMap<>();
  private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
  final List<String> legacy;

  private static final class Slot {
    final Supplier<BusinessAdapter.Session> factory;
    BusinessAdapter.Session session;

    Slot(Supplier<BusinessAdapter.Session> factory) {
      this.factory = factory;
    }

    synchronized BusinessAdapter.Session get() {
      if (session == null) session = factory.get();
      return session;
    }

    void close() {
      if (session != null) session.close();
    }
  }

  Postgres(
      PostgresAdapter adapter,
      @Value("${oc.source.url}") String url,
      @Value("${oc.source.username}") String user,
      @Value("${oc.source.password}") String password,
      @Value("${oc.source.schemas}") String allowed) {
    legacy =
        url.isBlank()
            ? List.of()
            : Arrays.stream(allowed.split(","))
                .map(String::strip)
                .filter(x -> !x.isBlank())
                .distinct()
                .toList();
    if (!url.isBlank()) {
      require(!legacy.isEmpty(), "请配置业务 schema");
      replace("default", () -> adapter.open("default", url, user, password, legacy, 5));
    }
  }

  <T> T reading(Supplier<T> task) {
    lock.readLock().lock();
    try {
      return task.get();
    } finally {
      lock.readLock().unlock();
    }
  }

  void replace(String code, Supplier<BusinessAdapter.Session> factory) {
    lock.writeLock().lock();
    try {
      Slot old = slots.remove(code);
      if (factory != null) slots.put(code, new Slot(factory));
      if (old != null) old.close();
    } finally {
      lock.writeLock().unlock();
    }
  }

  @PreDestroy
  void close() {
    for (String code : List.copyOf(slots.keySet())) replace(code, null);
  }

  record Field(String table, String column, String type, boolean key, String comment) {}

  static String code(String path) {
    int i = path.indexOf(':');
    return i < 0 ? "default" : path.substring(0, i);
  }

  static String path(String code, String local) {
    return code.equals("default") ? local : code + ":" + local;
  }

  static Set<String> codes(Collection<ObjectType> types, List<Link> links) {
    var ids = new TreeSet<String>();
    for (var o : types)
      if (o != null)
        for (var s : o.sources()) if (s != null && s.table() != null) ids.add(code(s.table()));
    for (var l : links)
      if (l != null && l.table() != null && !l.table().isBlank()) ids.add(code(l.table()));
    return ids;
  }

  private BusinessAdapter.Session session(String code) {
    var slot = slots.get(code);
    require(slot != null, "业务数据源未配置或已停用 " + code);
    return slot.get();
  }

  // Browsing remains available during an outage. Explicit reads must never return a partial result.
  <T> List<T> collect(Set<String> ids, BiFunction<String, BusinessAdapter.Session, List<T>> fetch) {
    return reading(
        () -> {
          List<T> out = new ArrayList<>();
          for (String id : ids == null ? slots.keySet() : ids) {
            try {
              out.addAll(fetch.apply(id, session(id)));
            } catch (RuntimeException unavailable) {
              if (ids != null) throw invalid("业务数据源不可用，请检查配置和连接 " + id);
            }
          }
          return out;
        });
  }

  public List<Field> fields() {
    return fields(null);
  }

  public List<Field> fields(Set<String> ids) {
    return collect(
        ids,
        (code, s) ->
            s.fields().stream()
                .map(
                    f ->
                        new Field(
                            path(code, f.table()), f.column(), f.type(), f.key(), f.comment()))
                .toList());
  }

  static String quote(String name) {
    return "\"" + name.replace("\"", "\"\"") + "\"";
  }

  boolean needsMerge(Set<String> codes) {
    return codes.size() > 1 || codes.size() == 1 && !session(codes.iterator().next()).nativeJoins();
  }

  String identifier(String path, String name) {
    return session(code(path)).identifier(name);
  }

  String text(String path, String name) {
    return session(code(path)).text(name);
  }

  List<List<String>> sample(String path, List<String> columns, int limit) {
    return reading(
        () -> {
          var s = session(code(path));
          if (!(s instanceof JdbcReader reader)) throw Model.invalid("当前驱动不支持数据画像");
          return reader.sample(path.substring(path.indexOf(':') + 1), columns, limit);
        });
  }

  String table(String path) {
    return reading(() -> session(code(path)).table(path.substring(path.indexOf(':') + 1)));
  }

  List<Map<String, Object>> query(String path, String statement, Object... params) {
    return reading(() -> session(code(path)).query(statement, params));
  }
}
