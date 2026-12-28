package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import java.sql.Driver;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Only server-registered drivers are eligible. User input is never used to load a class. */
@Component
@ConfigurationProperties("oc.jdbc")
final class JdbcDrivers {
  record Type(
      String databaseType,
      String label,
      String driverClassName,
      String template,
      boolean installed) {}

  public record Extra(String label, String driverClassName, String template, String urlPattern) {}

  private record Entry(Type type, Pattern url) {}

  private final Map<String, Entry> entries = new LinkedHashMap<>();
  private static final String HOST =
      "(?:[A-Za-z0-9][A-Za-z0-9.-]{0,254}|\\[[0-9a-fA-F:]+\\])(?::(?:[1-9][0-9]{0,3}|[1-5][0-9]{4}|6[0-4][0-9]{3}|65[0-4][0-9]{2}|655[0-2][0-9]|6553[0-5]))?";
  private static final String DB = "[\\p{L}0-9_-]{1,128}";
  private static final String MYSQL_OPTIONS =
      "(?:[?](?:sslMode|useSSL|serverTimezone|characterEncoding|useUnicode)=[A-Za-z0-9_/+-]+(?:&(?:sslMode|useSSL|serverTimezone|characterEncoding|useUnicode)=[A-Za-z0-9_/+-]+)*)?";

  JdbcDrivers() {
    register(
        "POSTGRESQL",
        "PostgreSQL",
        "org.postgresql.Driver",
        "jdbc:postgresql://localhost:5432/business",
        "jdbc:postgresql://"
            + HOST
            + "/"
            + DB
            + "(?:[?](?:sslmode|ssl|ApplicationName|connectTimeout|socketTimeout)=[A-Za-z0-9_.-]+(?:&(?:sslmode|ssl|ApplicationName|connectTimeout|socketTimeout)=[A-Za-z0-9_.-]+)*)?");
    register(
        "H2",
        "H2 (TCP)",
        "org.h2.Driver",
        "jdbc:h2:tcp://localhost:9092/business",
        "jdbc:h2:(?:tcp|ssl)://" + HOST + "/(?:mem:)?" + DB);
    register(
        "MYSQL",
        "MySQL",
        "com.mysql.cj.jdbc.Driver",
        "jdbc:mysql://localhost:3306/business",
        "jdbc:mysql://" + HOST + "/" + DB + MYSQL_OPTIONS);
    register(
        "MARIADB",
        "MariaDB",
        "org.mariadb.jdbc.Driver",
        "jdbc:mariadb://localhost:3306/business",
        "jdbc:mariadb://" + HOST + "/" + DB + MYSQL_OPTIONS);
    register(
        "SQLSERVER",
        "SQL Server",
        "com.microsoft.sqlserver.jdbc.SQLServerDriver",
        "jdbc:sqlserver://localhost:1433;databaseName=business;encrypt=true",
        "jdbc:sqlserver://"
            + HOST
            + ";databaseName="
            + DB
            + "(?:;encrypt=(?:true|false|strict))?;?");
    register(
        "ORACLE",
        "Oracle",
        "oracle.jdbc.OracleDriver",
        "jdbc:oracle:thin:@//localhost:1521/ORCLPDB1",
        "jdbc:oracle:thin:@//" + HOST + "/" + DB);
  }

  public void setExtra(Map<String, Extra> extra) {
    extra.forEach(
        (key, x) ->
            register(
                key.toUpperCase(Locale.ROOT),
                x.label,
                x.driverClassName,
                x.template,
                x.urlPattern));
  }

  private void register(String id, String name, String driver, String template, String regex) {
    require(id.matches("[A-Z][A-Z0-9_]{0,31}") && !entries.containsKey(id), "数据库类型重复或无效");
    boolean installed;
    try {
      installed =
          Driver.class.isAssignableFrom(Class.forName(driver, false, getClass().getClassLoader()));
    } catch (ClassNotFoundException | LinkageError missing) {
      installed = false;
    }
    var pattern = Pattern.compile(regex);
    require(pattern.matcher(template).matches(), "请检查 JDBC 地址模板 " + id);
    entries.put(id, new Entry(new Type(id, name, driver, template, installed), pattern));
  }

  List<Type> types() {
    return entries.values().stream().map(Entry::type).toList();
  }

  Type resolve(String id, String driver, String url, boolean connect) {
    var entry = entries.get(id);
    require(entry != null, "请选择已注册的数据库类型");
    Type t = entry.type;
    require(driver == null || t.driverClassName.equals(driver), "驱动类与数据库类型不匹配");
    require(
        url != null
            && url.length() <= 2048
            && entry.url.matcher(url).matches()
            && !Pattern.compile(
                    "(?i)(?:[?;&](?:user(?:name)?|password|pwd|token|secret)=|//[^/]*@)")
                .matcher(url)
                .find(),
        "请检查 JDBC URL 格式及允许的参数，账号和密码需单独填写");
    require(!connect || t.installed, "服务端未安装 " + t.label + " JDBC 驱动，请引入依赖并重启");
    return t;
  }
}
