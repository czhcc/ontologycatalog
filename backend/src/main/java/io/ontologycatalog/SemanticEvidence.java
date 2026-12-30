// Adapted from NVIDIA/auto-ontology semantic/{visit_enter,semantic_fk,embed}.py (Apache-2.0).
// Copyright (c) 2026, NVIDIA CORPORATION & AFFILIATES. Java implementation for JDBC.
package io.ontologycatalog;

import static io.ontologycatalog.GenerationMetadata.*;

import java.util.*;
import java.util.function.*;

final class SemanticEvidence {
  record Stats(int rows, int nonNull, int distinct, boolean candidate) {}

  record Match(String name, double score) {}

  // Raw value sets are transient. A statistical candidate is not a database constraint.
  private final Map<String, Map<String, Set<String>>> values = new HashMap<>();
  private final Map<String, double[]> vectors = new HashMap<>();
  private final Map<String, String> documents = new LinkedHashMap<>();

  Map<String, Stats> profile(Postgres db, Table table, int limit) {
    var names =
        table.columns().stream().filter(c -> c.logical() != null).map(Column::column).toList();
    if (names.isEmpty()) return Map.of();
    var rows = db.sample(table.table(), names, limit);
    var stats = new LinkedHashMap<String, Stats>();
    var keys = new LinkedHashMap<String, Set<String>>();
    values.put(table.table(), keys);
    for (int i = 0; i < names.size(); i++) {
      var set = new LinkedHashSet<String>();
      int count = 0;
      for (var row : rows) {
        String value = row.get(i);
        if (value != null) {
          count++;
          set.add(value);
        }
      }
      stats.put(
          names.get(i),
          new Stats(rows.size(), count, set.size(), count > 0 && set.size() >= count * .95));
      if (table.field(names.get(i)).key()
          || MappingValidator.keyType(table.field(names.get(i)).type()))
        keys.put(names.get(i), set);
    }
    return stats;
  }

  // Explicit opt-in: only common, low-cardinality enum values, never free text or identifiers.
  List<String> examples(String table, String name) {
    if (!name.toLowerCase(Locale.ROOT).matches("(.*_)?(status|state|type|category|gender|xb|zt)"))
      return List.of();
    var set = values.getOrDefault(table, Map.of()).get(name);
    if (set == null || set.size() > 10) return List.of();
    return set.stream().filter(v -> v.matches("[\\p{IsHan}a-zA-Z]{1,10}")).limit(3).toList();
  }

  // A sample can miss a parent. Only report overlap, never infer identity from it alone.
  boolean supports(String table, String col, String target, String key) {
    var a = values.getOrDefault(table, Map.of()).get(col);
    var b = values.getOrDefault(target, Map.of()).get(key);
    // Dense, short integer sequences frequently match unrelated surrogate keys.
    return a != null
        && b != null
        && !a.isEmpty()
        && b.containsAll(a)
        && !a.stream().allMatch(v -> v.matches("[0-9]{1,3}"));
  }

  boolean disjoint(String table, String col, String target, String key) {
    var a = values.getOrDefault(table, Map.of()).get(col);
    var b = values.getOrDefault(target, Map.of()).get(key);
    return a != null && b != null && !a.isEmpty() && !b.isEmpty() && Collections.disjoint(a, b);
  }

  String overlap(String table, String col, String target, String key) {
    var a = values.getOrDefault(table, Map.of()).get(col);
    var b = values.getOrDefault(target, Map.of()).get(key);
    if (a == null || b == null || a.isEmpty() || b.isEmpty()) return "";
    long matched = a.stream().filter(b::contains).count();
    return "样本匹配 " + matched + "/" + a.size() + " 个不同值";
  }

  void add(String id, String text) {
    documents.put(id, text);
  }

  void embed(Function<List<String>, List<double[]>> call) {
    var pending =
        documents.values().stream().distinct().filter(k -> !vectors.containsKey(k)).toList();
    for (int i = 0; i < pending.size(); i += 8) {
      var batch = pending.subList(i, Math.min(i + 8, pending.size()));
      var results = call.apply(batch);
      for (int n = 0; n < batch.size(); n++) vectors.put(batch.get(n), results.get(n));
    }
  }

  static double cosine(double[] a, double[] b) {
    if (a.length != b.length) throw OpenAiClient.failure("向量维度有变化，请检查模型");
    double s = 0;
    for (int i = 0; i < a.length; i++) s += a[i] * b[i];
    return s;
  }

  List<Match> nearest(String id, Map<String, String> candidates, int k) {
    if (!documents.containsKey(id)) return List.of();
    var a = vectors.get(documents.get(id));
    return candidates.entrySet().stream()
        .filter(e -> documents.containsKey(e.getKey()))
        .map(
            e ->
                new Match(
                    e.getValue(),
                    Math.round(1000 * cosine(a, vectors.get(documents.get(e.getKey())))) / 1000.0))
        .sorted(Comparator.comparingDouble(Match::score).reversed().thenComparing(Match::name))
        .limit(k)
        .toList();
  }
}
