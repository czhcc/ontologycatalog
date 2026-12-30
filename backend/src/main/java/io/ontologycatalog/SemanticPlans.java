package io.ontologycatalog;

import static io.ontologycatalog.GenerationMetadata.*;
import static io.ontologycatalog.OntologyDerivation.*;
import static io.ontologycatalog.SemanticCompiler.*;

import java.util.*;

/** Reconcile generated terms with immutable physical evidence and existing bindings. */
final class SemanticPlans {
  private final State state;
  private final SemanticEvidence evidence;
  private final Map<String, Plan> plans = new LinkedHashMap<>();
  private final Map<String, Table> tables = new HashMap<>();
  private final Map<String, Model.ObjectType> owners = new HashMap<>();
  private final Set<String> directions = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
  private final Set<String> codes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
  private final Set<String> joins = new HashSet<>();
  private final Set<String> labels = new HashSet<>();
  private final Map<String, Set<String>> attributes = new HashMap<>(), names = new HashMap<>();
  private final Map<String, String> merges = new HashMap<>();

  private SemanticPlans(Model base, State s, List<Plan> rules, SemanticEvidence e) {
    state = s;
    evidence = e;
    for (var t : s.schema) tables.put(t.table(), t);
    for (var p : rules) if (s.terms.containsKey(p.table())) plans.put(p.table(), p);
    for (var link : base.links()) {
      if ("JOIN_TABLE".equals(link.method())) joins.add(link.table());
      directions.add(link.name());
      directions.add(link.inverse());
    }
    for (var o : base.objects()) {
      codes.add(o.name());
      labels.add(o.label());
      for (var src : o.sources()) {
        owners.put(src.table(), o);
        keys(src.table()).add(o.key());
        for (var f : o.properties()) {
          keys(src.table()).add(f.name());
          display(src.table()).add(f.label());
        }
      }
    }
  }

  private Set<String> keys(String path) {
    return attributes.computeIfAbsent(path, k -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER));
  }

  private Set<String> display(String path) {
    return names.computeIfAbsent(path, k -> new HashSet<>());
  }

  static List<Plan> build(Model base, State s, List<Plan> rules, SemanticEvidence e) {
    var b = new SemanticPlans(base, s, rules, e);
    if (s.options.merge()) b.findExtensions();
    var result = new ArrayList<Plan>();
    for (var p : b.plans.values()) result.add(b.convert(p));
    return result;
  }

  private boolean compatible(Plan p, String column, String target) {
    var q = plans.get(target);
    return q != null
        && !q.key().isEmpty()
        && q.role() != Role.JOIN
        && q.role() != Role.SKIP
        && tables
            .get(p.table())
            .field(column)
            .type()
            .equals(tables.get(target).field(q.key()).type());
  }

  private void findExtensions() {
    for (var p : plans.values()) {
      String src = p.table(), target = state.terms.get(src).mergeInto();
      if (p.role() != Role.OBJECT
          || target.isBlank()
          || src.equals(target)
          || !compatible(p, p.key(), target)) continue;
      var q = plans.get(target);
      String match = evidence.overlap(src, p.key(), target, q.key());
      if (!state.terms.get(target).mergeInto().isBlank()
          || evidence.disjoint(src, p.key(), target, q.key())) {
        state.warnings.add(src + " 合并证据冲突，保留独立对象");
        continue;
      }
      merges.put(src, target);
      state.warnings.add(src + " 建议合并到 " + target + "，请确认使用同一套业务编号。" + match);
    }
  }

  private static String unique(Set<String> used, String base) {
    String value = base;
    for (int n = 2; !used.add(value); n++) {
      String suffix = Integer.toString(n);
      value = base.substring(0, Math.min(base.length(), 63 - suffix.length())) + suffix;
    }
    return value;
  }

  private Names link(Names suggestion, String fallback, String label) {
    var a = suggestion == null ? fallback : suggestion.name();
    var b =
        suggestion == null
            ? "reverse" + Character.toUpperCase(a.charAt(0)) + a.substring(1)
            : suggestion.inverse();
    return new Names(
        unique(directions, a.substring(0, Math.min(a.length(), 63))),
        unique(directions, b.substring(0, Math.min(b.length(), 63))),
        suggestion == null ? label : suggestion.label());
  }

  private Plan convert(Plan p) {
    var path = p.table();
    var t = tables.get(path);
    var term = state.terms.get(path);
    var existing = owners.get(path);
    String group = merges.getOrDefault(path, path);
    if (owners.containsKey(group)) group = owners.get(group).sources().getFirst().table();
    boolean consumed = merges.containsKey(path) || p.role() == Role.JOIN || joins.contains(path);
    String code = existing == null ? consumed ? term.name() : unique(codes, term.name()) : p.name();
    String label =
        existing == null ? consumed ? term.label() : unique(labels, term.label()) : p.label();
    var fields = new ArrayList<FieldPlan>();
    var refs = new ArrayList<FieldPlan>();
    var descriptions = new LinkedHashMap<String, String>();
    keys(group).add("objectId");
    for (var f : p.columns()) {
      String col = f.column();
      var a = term.attributes().get(col);
      descriptions.put(col, a.description());
      boolean bound =
          existing != null
              && existing.properties().stream()
                  .anyMatch(x -> path.equals(x.table()) && col.equals(x.column()));
      String prop =
          bound
              ? f.name()
              : existing != null && col.equals(p.key())
                  ? existing.key()
                  : unique(keys(group), a.name());
      String display = bound ? f.label() : unique(display(group), a.label());
      String target = null, reason = "", confidence = "LOW";
      boolean declared = t.foreignKeys().stream().anyMatch(k -> k.columns().contains(col));
      boolean enabled = false;
      if (state.options.relations() && !col.equals(p.key()) && f.include()) {
        boolean guessed = false;
        if (declared) target = f.target();
        else if (!a.target().isEmpty() && compatible(p, col, a.target())) {
          target = a.target();
          guessed = true;
        } else target = f.target();
        if (target != null && !plans.containsKey(target) && !owners.containsKey(target))
          target = null;
        if (!declared && !a.target().isEmpty() && !guessed)
          state.warnings.add(path + "." + col + " 提议的目标无效或键类型不兼容，未自动采用");
        if (target != null) {
          String original = target;
          String overlap =
              plans.containsKey(target)
                  ? evidence.overlap(path, col, target, plans.get(target).key())
                  : "";
          target = merges.getOrDefault(target, target);
          reason = guessed ? "语义推断 → " + target : f.reason();
          if (!overlap.isBlank()) reason += " · " + overlap;
          boolean conflict = guessed && f.target() != null && !f.target().equals(original);
          if (conflict) reason += " · 与规则候选冲突";
          enabled =
              declared
                  || guessed
                      && !conflict
                      && original.equals(target)
                      && evidence.supports(path, col, original, plans.get(original).key());
          confidence = declared ? "HIGH" : enabled ? "MEDIUM" : "LOW";
          if (!enabled) reason += " · 需确认";
        } else if (declared) reason = f.reason();
      }
      var relation = link(a.link(), prop + "Relation", "关联" + display.replaceFirst("编号$", ""));
      var next =
          new FieldPlan(
              col, f.include(), prop, display, target, enabled, relation, confidence, reason);
      fields.add(next);
      if (target != null) refs.add(next);
    }
    boolean pair = refs.size() == 2;
    Role role;
    String reason;
    String confidence = "MEDIUM";
    if (existing != null) {
      role = Role.EXISTING;
      reason = "沿用对象与绑定字段";
    } else if (joins.contains(path)) {
      role = Role.SKIP;
      reason = p.reason();
    } else if (merges.containsKey(path)) {
      role = Role.MERGE;
      reason = "同一实体的扩展表，请核对编号";
      confidence = "LOW";
    } else if (pair && fields.size() == 2) {
      role = Role.JOIN;
      reason = "双端点中间表";
    } else if (p.key().isEmpty()) {
      role = Role.LOGICAL;
      confidence = "LOW";
      reason =
          t.indexes().stream().anyMatch(i -> i.primaryKey() && i.columns().size() > 1)
              ? "复合主键，暂不绑定"
              : "未确定非空单列唯一键，仅逻辑建模";
      if (!t.keys().isEmpty()) reason = "多个可选键，请手动选择后绑定";
      if (!code.equals(term.name()) || !label.equals(term.label())) {
        role = Role.SKIP;
        reason = "同名逻辑对象，请确认后再添加";
      }
      state.warnings.add(path + " · " + reason);
    } else if (pair) {
      role = Role.EDGE;
      reason = "独立标识与两个关联端点";
    } else {
      role = Role.OBJECT;
      reason = "单列唯一键 · " + term.description();
    }
    String left = pair ? refs.getFirst().column() : "", right = pair ? refs.getLast().column() : "";
    boolean connect =
        pair
            && (role == Role.JOIN || role == Role.EDGE)
            && refs.stream().allMatch(FieldPlan::enabled);
    var association =
        link(
            pair ? term.association() : null,
            Character.toLowerCase(code.charAt(0)) + code.substring(1) + "Association",
            label);
    String title = term.title();
    if (!term.attributes().containsKey(title)) {
      String proposed = title;
      title =
          fields.stream()
              .filter(f -> f.name().equals(proposed))
              .map(FieldPlan::column)
              .findFirst()
              .orElse("");
    }
    if (title.isBlank() || title.equals(p.key())) {
      title =
          fields.stream()
              .filter(
                  f ->
                      !f.column().equals(p.key())
                          && (f.label().endsWith("名称")
                              || f.label().equals("姓名")
                              || f.column().matches("(?i)name|title|full_name")))
              .map(FieldPlan::column)
              .findFirst()
              .orElse(title);
    }
    return new Plan(
        path,
        role,
        code,
        label,
        p.key(),
        merges.getOrDefault(path, ""),
        left,
        right,
        connect,
        association,
        fields,
        confidence,
        reason,
        new Details(title, term.description(), descriptions));
  }
}
