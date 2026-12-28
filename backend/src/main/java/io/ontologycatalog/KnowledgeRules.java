// Adapted from Unity Catalog DomainRepository, PageRepository and MergeRequestParser
// (Apache-2.0). References use stable page IDs, including across domains.
package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

final class KnowledgeRules {
  private static final Pattern ICON = Pattern.compile("^[a-z0-9-]{1,64}$");
  private static final Pattern COLOR = Pattern.compile("^#[0-9A-Fa-f]{6}$");

  record DomainIcon(String getName, String getColor) {}

  private static void validate(String subtitle, String description, DomainIcon icon) {
    if ((subtitle != null && subtitle.length() > 280)
        || (description != null && description.length() > 4096)) {
      throw invalid("Domain text is too long");
    }
    if (icon != null
        && (icon.getName() == null
            || !ICON.matcher(icon.getName()).matches()
            || icon.getColor() == null
            || !COLOR.matcher(icon.getColor()).matches())) {
      throw invalid("Invalid icon");
    }
  }

  static void domain(Model model) {
    MappingValidator.domain(model.domain());
    if (model.tagKey() != null) TagKeys.validate(model.tagKey());
    validate(
        model.subtitle(),
        model.description(),
        model.iconName() == null && model.iconColor() == null
            ? null
            : new DomainIcon(model.iconName(), model.iconColor()));
  }

  static List<String> normalizeSynonyms(List<String> values) {
    if (values == null) return List.of();
    if (values.size() > 50) throw invalid("synonyms must have at most 50 entries");
    TreeSet<String> synonyms = new TreeSet<>();
    for (String synonym : values) {
      if (synonym == null) throw invalid("synonyms must each be 1 to 200 characters");
      String trimmed = synonym.trim();
      if (trimmed.isEmpty() || trimmed.length() > 200) {
        throw invalid("synonyms must each be 1 to 200 characters");
      }
      synonyms.add(trimmed);
    }
    return List.copyOf(synonyms);
  }

  static void checkNotes(String kind, Notes n) {
    if (n == null) return;
    require(n.description() == null || n.description().length() <= 4096, "描述最多4096字符");
    require(n.owner() == null || n.owner().length() <= 255, "负责人过长");
    require(
        n.axioms() == null
            || ("RELATIONSHIP".equals(kind)
                && n.axioms().getBytes(StandardCharsets.UTF_8).length <= 65536),
        "公理仅限关系，最多64 KiB");
    Set<Ref> unique = new HashSet<>();
    for (Ref r : n.refs()) {
      require(r != null && r.category() != null && unique.add(r), "空引用或重复引用");
      require(
          (r.target() != null ? 1 : 0) + (r.url() != null ? 1 : 0) + (r.table() != null ? 1 : 0)
              == 1,
          "每条引用必须指定一个目标");
      String type = requiredType(r.category());
      if (type != null) require(kind.equals(type) && r.target() != null, "语义关联必须在相同类型的类或关系之间建立");
      if (r.url() != null) {
        URI u = URI.create(r.url());
        require(
            r.url().length() <= 2048
                && u.getHost() != null
                && ("https".equalsIgnoreCase(u.getScheme())
                    || "http".equalsIgnoreCase(u.getScheme())),
            "来源网址须为 HTTP(S)");
      }
    }
  }

  static String requiredType(String category) {
    return switch (category) {
      case "CHILD_OF", "EQUIVALENT_TO", "REPLACES" -> "CLASS";
      case "CHILD_RELATIONSHIP_OF", "EQUIVALENT_RELATIONSHIP" -> "RELATIONSHIP";
      case "SOURCE", "RELATED_ASSETS" -> null;
      default -> throw invalid("无效的关联类别");
    };
  }
}
