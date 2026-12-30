// Adapted from czhcc/agent-graph (f5472de), model management.
package io.ontologycatalog;

import static io.ontologycatalog.Model.require;

import io.ontologycatalog.ModelProfile.Type;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class ModelCatalog {
  record View(
      UUID id,
      String name,
      String modelName,
      String baseUrl,
      Type modelType,
      Integer dimensions,
      boolean enabled,
      boolean preferred,
      long version) {
    View(ModelProfile row) {
      this(
          row.id,
          row.name,
          row.modelName,
          row.baseUrl,
          row.modelType,
          row.dimensions,
          row.enabled,
          row.preferred,
          row.version);
    }
  }

  record Edit(
      String name,
      String modelName,
      String baseUrl,
      Type modelType,
      Integer dimensions,
      String apiKey,
      boolean enabled,
      Boolean preferred,
      Long expectedVersion) {
    @Override
    public String toString() {
      return "Model configuration [redacted]";
    }
  }

  record Selection(View profile, String key) {
    @Override
    public String toString() {
      return "Model selection [redacted]";
    }
  }

  private final Identities ids;

  private final EntityManager em;
  private final ModelSecrets secrets;

  ModelCatalog(EntityManager em, ModelSecrets secrets, Identities ids) {
    this.ids = ids;
    this.em = em;
    this.secrets = secrets;
  }

  public List<View> list() {
    return em.createQuery("from ModelProfile order by name", ModelProfile.class)
        .getResultStream()
        .map(View::new)
        .toList();
  }

  private ModelProfile locked(UUID id, Long expected) {
    var row = em.find(ModelProfile.class, id, LockModeType.PESSIMISTIC_WRITE);
    if (row == null) throw new Catalog.Missing();
    if (expected == null || expected != row.version) {
      throw new Catalog.Conflict();
    }
    return row;
  }

  @Transactional
  public View save(UUID id, Edit edit) {
    ids.lock();
    require(!Boolean.TRUE.equals(edit.preferred()) || edit.enabled(), "默认模型必须启用");
    String name = clean(edit.name(), 80, "显示名称");
    String modelName = clean(edit.modelName(), 200, "模型标识");
    String url = url(edit.baseUrl());
    var row = id == null ? new ModelProfile() : locked(id, edit.expectedVersion());
    // Legacy clients omit modelType. An existing credential stays bound to its original use.
    Type type = edit.modelType() == null ? row.modelType : edit.modelType();
    require(id == null || type == row.modelType, "已保存模型的类型不可更改，请新增配置");
    require(
        edit.dimensions() == null || (type == Type.EMBEDDING && edit.dimensions() > 0),
        "只有向量模型可配置期望维度，维度须为正整数");
    row.modelType = type;
    row.dimensions = edit.dimensions();
    if (!em.createQuery("from ModelProfile where name=:name and id<>:id", ModelProfile.class)
        .setParameter("name", name)
        .setParameter("id", row.id)
        .getResultList()
        .isEmpty()) {
      throw Model.invalid("显示名称已存在");
    }
    boolean newKey = edit.apiKey() != null && !edit.apiKey().isBlank();
    require(newKey || url.equals(row.baseUrl), "新增模型或修改服务地址时须填写 API Key");
    boolean makeDefault =
        edit.enabled()
            && (Boolean.TRUE.equals(edit.preferred())
                || (edit.preferred() == null && row.preferred)
                || (!row.enabled && preferred(type).isEmpty()));
    if (makeDefault) {
      for (var other : preferred(type)) other.preferred = false;
    }
    row.preferred = makeDefault;
    row.name = name;
    row.modelName = modelName;
    row.baseUrl = url;
    row.enabled = edit.enabled();
    if (newKey) row.encryptedKey = secrets.encrypt(row, clean(edit.apiKey(), 4096, "API Key"));
    if (id == null) em.persist(row);
    em.flush();
    return new View(row);
  }

  @Transactional
  public void delete(UUID id, Long expected) {
    ids.lock();
    em.remove(locked(id, expected));
  }

  private List<ModelProfile> preferred(Type type) {
    return em.createQuery(
            "from ModelProfile where preferred=true and modelType=:type", ModelProfile.class)
        .setParameter("type", type)
        .getResultList();
  }

  public Selection resolveForTest(UUID id) {
    return selection(em.find(ModelProfile.class, id));
  }

  public Selection resolve(UUID id, Type required) {
    var row =
        id == null
            ? preferred(required).stream().findFirst().orElse(null)
            : em.find(ModelProfile.class, id);
    require(row == null || row.modelType == required, "模型类型不匹配，请选择对应类型的模型");
    return selection(row);
  }

  private Selection selection(ModelProfile row) {
    require(row != null, "请选择模型或先配置默认模型");
    require(row.enabled, "模型已停用，请重新选择");
    return new Selection(new View(row), secrets.decrypt(row));
  }

  private static String clean(String value, int limit, String field) {
    require(
        value != null
            && !value.isBlank()
            && value.length() <= limit
            && value.chars().noneMatch(Character::isISOControl),
        "请检查" + field + "，最多 " + limit + " 个字符");
    return value.strip();
  }

  private static String url(String value) {
    String text = clean(value, 512, "服务地址").replaceFirst("/+$", "");
    URI uri;
    try {
      uri = URI.create(text);
    } catch (IllegalArgumentException ex) {
      throw new IllegalArgumentException("服务地址格式无效");
    }
    require(
        uri.getHost() != null
            && uri.getUserInfo() == null
            && uri.getQuery() == null
            && uri.getFragment() == null
            && uri.getPort() != 0
            && uri.getPort() <= 65535
            && ("https".equalsIgnoreCase(uri.getScheme())
                || "http".equalsIgnoreCase(uri.getScheme())),
        "请填写 HTTP(S) 服务根地址，不要包含账号、查询参数或锚点");
    require(
        !uri.getPath().endsWith("/chat/completions") && !uri.getPath().endsWith("/embeddings"),
        "请填写服务根地址，去掉 /chat/completions 或 /embeddings");
    return text;
  }
}
