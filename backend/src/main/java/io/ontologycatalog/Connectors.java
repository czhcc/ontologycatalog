package io.ontologycatalog;

import static io.ontologycatalog.MappingValidator.blank;
import static io.ontologycatalog.Model.*;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.regex.*;
import org.springframework.stereotype.Component;

// Java port of UC's markdown_folder, csv_glossary and catalog_metadata connectors
// (Apache-2.0). Read uploaded UTF-8 text, never server-side file paths.
@Component
class Connectors {
  record File(String name, String text, Instant updated) {}

  record Item(
      String externalId,
      String title,
      String body,
      List<String> synonyms,
      List<String> tables,
      String url,
      Instant updated,
      String column) {
    List<Ref> links() {
      var links = new ArrayList<Ref>();
      for (String table : tables) links.add(new Ref("RELATED_ASSETS", null, null, table));
      if (!blank(url)) links.add(new Ref("SOURCE", null, url, null));
      return links;
    }

    Item normalized(Map<String, Set<String>> fields) {
      require(!blank(externalId) && externalId.length() <= 512, "外部标识为空或过长");
      MappingValidator.label(title);
      require(!blank(body) && body.length() <= 262144, "正文为空或超过 256K 字符");
      require(
          !body.contains("\0") && !title.contains("\0") && !externalId.contains("\0"), "不能包含空字符");
      var assets = new TreeSet<String>();
      if (tables != null)
        for (String table : tables) {
          require(table != null && fields.containsKey(table), "业务表不可读 " + table);
          assets.add(table);
        }
      if (column != null)
        require(assets.size() == 1 && fields.get(assets.first()).contains(column), "字段不存在");
      var item =
          new Item(
              externalId,
              title.strip(),
              body.strip(),
              KnowledgeRules.normalizeSynonyms(synonyms),
              List.copyOf(assets),
              blank(url) ? null : url,
              updated,
              column);
      KnowledgeRules.checkNotes("DEFAULT", new Notes(null, null, null, null, item.links(), null));
      return item;
    }
  }

  private final GenerationMetadata metadata;
  private final FieldCatalog pg;

  Connectors(GenerationMetadata metadata, FieldCatalog pg) {
    this.metadata = metadata;
    this.pg = pg;
  }

  Map<String, Set<String>> fields() {
    return fields(null);
  }

  Map<String, Set<String>> fields(KnowledgeSources.Source source) {
    boolean scoped = source != null && "POSTGRES_METADATA".equals(source.kind());
    Map<String, Set<String>> result = new TreeMap<>();
    for (var f : scoped ? pg.fields(Set.of(source.dataSource())) : pg.fields())
      result.computeIfAbsent(f.table(), t -> new TreeSet<>()).add(f.column());
    return result;
  }

  List<Item> preview(KnowledgeSources.Source source, List<File> files) {
    require(source.enabled(), "知识源已停用");
    List<Item> rows = new ArrayList<>();
    var fields = fields(source);
    if ("POSTGRES_METADATA".equals(source.kind())) {
      for (var t : metadata.read(source.dataSource())) {
        if (!blank(t.comment()))
          rows.add(
              new Item(
                  "table/" + t.table(),
                  t.table(),
                  t.comment(),
                  null,
                  List.of(t.table()),
                  null,
                  null,
                  null));
        for (var c : t.columns())
          if (!blank(c.comment())) {
            String path = t.table() + "." + c.column();
            rows.add(
                new Item(
                    "column/" + path,
                    path,
                    c.comment(),
                    null,
                    List.of(t.table()),
                    null,
                    null,
                    c.column()));
          }
      }
    } else {
      require(files != null && !files.isEmpty() && files.size() <= 100, "请上传 1 至 100 个文件");
      int total = 0;
      for (File f : files) {
        require(f != null && !blank(f.name()) && !blank(f.text()), "文件为空");
        require((total += f.text().length()) <= 5_000_000, "单次导入最多 500 万字符");
        int count = rows.size();
        String content =
            f.text().replaceFirst("^\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');
        String url =
            blank(source.baseUrl())
                ? null
                : source.baseUrl().replaceFirst("/+$", "")
                    + "/"
                    + URLEncoder.encode(f.name(), StandardCharsets.UTF_8).replace("+", "%20");
        switch (source.kind()) {
          case "MARKDOWN" -> markdown(f, content, url, fields.keySet(), rows);
          case "CSV_GLOSSARY" -> glossary(f, content, url, rows);
          default -> throw invalid("API 类型请通过同步接口提交");
        }
        require(rows.size() > count, "未解析到记录 " + f.name());
      }
    }
    require(!rows.isEmpty(), "没有可导入的记录，保留原有知识");
    var ids = new HashSet<>();
    for (var row : rows) require(ids.add(row.externalId()), "重复外部标识 " + row.externalId());
    return rows.stream().map(item -> item.normalized(fields)).toList();
  }

  private static void markdown(
      File file, String text, String url, Set<String> tables, List<Item> rows) {
    String title = file.name().replaceFirst("(?i)\\.md$", ""), heading = null, fence = "";
    var lines = new StringBuilder();
    var headings = new HashMap<String, Integer>();
    for (String line : text.split("\n", -1)) {
      String s = line.stripLeading();
      if (fence.isEmpty() && s.startsWith("# ") && heading == null && lines.toString().isBlank()) {
        title = s.substring(2).strip();
        continue;
      }
      if (fence.isEmpty() && s.startsWith("## ")) {
        section(
            file,
            heading == null ? title : heading,
            heading,
            lines.toString(),
            url,
            tables,
            rows,
            headings);
        lines.setLength(0);
        heading = s.substring(3).strip();
        continue;
      }
      if (fence.isEmpty() && (s.startsWith("~~~") || s.startsWith("```")))
        fence = s.substring(0, 3);
      else if (!fence.isEmpty() && s.startsWith(fence)) fence = "";
      lines.append(line).append('\n');
    }
    section(
        file,
        heading == null ? title : heading,
        heading,
        lines.toString(),
        url,
        tables,
        rows,
        headings);
  }

  private static final Pattern NAME =
      Pattern.compile(
          "(?<![\\p{L}\\p{N}_.:])((?:[a-z][a-z0-9_-]*:)?[\\w]+\\.[\\w]+)(?:\\.\\w+)?(?![\\w.])");

  private static void section(
      File file,
      String title,
      String heading,
      String body,
      String url,
      Set<String> tables,
      List<Item> rows,
      Map<String, Integer> headings) {
    if (body.isBlank()) return;
    var assets = new LinkedHashSet<String>();
    var m = NAME.matcher(body);
    while (m.find()) if (tables.contains(m.group(1))) assets.add(m.group(1));
    String key = file.name();
    if (heading != null) {
      int n = headings.merge(heading, 1, Integer::sum);
      key += "#" + heading + (n == 1 ? "" : "-" + n);
    }
    rows.add(new Item(key, title, body, null, List.copyOf(assets), url, file.updated(), null));
  }

  static List<List<String>> csv(String text) {
    var result = new ArrayList<List<String>>();
    var row = new ArrayList<String>();
    var field = new StringBuilder();
    boolean quote = false, closed = false;
    for (int i = 0; i <= text.length(); i++) {
      char c = i == text.length() ? '\n' : text.charAt(i);
      if (quote) {
        if (c != '"') field.append(c);
        else if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
          field.append('"');
          i++;
        } else {
          quote = false;
          closed = true;
        }
      } else if (c == ',' || c == '\n') {
        row.add(field.toString().strip());
        field.setLength(0);
        closed = false;
        if (c == '\n') {
          if (row.size() != 1 || !row.getFirst().isEmpty()) result.add(row);
          row = new ArrayList<>();
        }
      } else if (c == '"' && !closed && field.isEmpty()) quote = true;
      else {
        require(!closed && c != '"', "CSV 引号格式错误");
        field.append(c);
      }
    }
    require(!quote, "CSV 引号未闭合");
    return result;
  }

  private static List<String> split(List<String> row, int i) {
    return i < 0
        ? List.of()
        : Arrays.stream(row.get(i).split(";"))
            .map(String::strip)
            .filter(s -> !s.isEmpty())
            .distinct()
            .toList();
  }

  private static void glossary(File file, String text, String url, List<Item> rows) {
    var data = csv(text);
    require(!data.isEmpty(), "CSV 为空");
    var names = data.getFirst();
    int term = names.indexOf("term"), definition = names.indexOf("definition");
    require(
        term >= 0 && definition >= 0 && new HashSet<>(names).size() == names.size(),
        "CSV 需要 term、definition 且列名不能重复");
    for (var row : data.subList(1, data.size())) {
      require(row.size() == names.size(), "CSV 行列数不一致");
      rows.add(
          new Item(
              "term/" + row.get(term),
              row.get(term),
              row.get(definition),
              split(row, names.indexOf("synonyms")),
              split(row, names.indexOf("tables")),
              url,
              file.updated(),
              null));
    }
  }
}
