"""JDBC connection and query acceptance. Requires a disposable catalog and demo/jdbc-h2.sql over TCP."""
import os
import multisource as m

m.admin = m.session(os.getenv("OC_ADMIN_USER", "admin"), os.getenv("OC_ADMIN_PASSWORD", "123456"))
call, api = m.call, m.api
types = {t["databaseType"]: t for t in call(api + "/types")}
assert {"POSTGRESQL", "H2", "MYSQL", "MARIADB", "SQLSERVER", "ORACLE"} <= types.keys()
assert types["H2"]["installed"] and types["POSTGRESQL"]["installed"]
x = dict(code="sales", name="销售订单", databaseType="H2", driverClassName="org.h2.Driver",
         jdbcUrl="jdbc:h2:tcp://127.0.0.1:19092/business", username="REPORTER", password="demo-read",
         schemas=["SALES"], poolSize=3, enabled=True, revision=0)
for bad in [dict(databaseType="POSTGRESQL"), dict(driverClassName="unknown.Driver"),
            dict(jdbcUrl=x["jdbcUrl"]+";INIT=x"), dict(jdbcUrl="jdbc:h2:mem:workspace")]:
    call(api+"/test", dict(x, **bad), status=400)
for t in types.values():
    if not t["installed"]:
        missing = dict(x, code="missing", databaseType=t["databaseType"],
                       driverClassName=t["driverClassName"], jdbcUrl=t["template"])
        assert "未安装" in call(api+"/test", missing, status=400)["message"]
        call(api, missing, status=400)
        call(api, dict(missing, enabled=False))
        call(api+"/missing?expected=1", method="DELETE")
        break
m.check("driver registry, missing driver, URL and driver validation")
assert call(api+"/test", x)["tables"] == 2
call(api, x)
saved = next(s for s in call(api) if s["config"]["code"] == "sales")
assert saved["state"] == "ONLINE" and saved["tables"] == 2
assert "password" not in saved["config"] and saved["config"]["jdbcUrl"] == x["jdbcUrl"]
call(api+"/sales", dict(saved["config"], poolSize=4), "PUT")
call(api+"/test", dict(saved["config"], revision=2, jdbcUrl=x["jdbcUrl"]+"2"), status=400)
tables = {t["table"]: t for t in call("/generation/tables?source=sales")}
orders, regions = "sales:SALES.ORDERS", "sales:SALES.REGIONS"
assert set(tables) == {orders, regions}  # INTERNAL exists but has no SELECT grant
assert tables[orders]["foreignKeys"][0]["target"] == regions
assert tables[orders]["columns"][0]["key"]
assert tables[orders]["columns"][2]["logical"] == "DECIMAL"
base = "/domains/jdbcsales"
plans = call(base+"/generation/analyze?expected=0", [orders, regions])
assert call(base+"/generation/preview?expected=0", dict(plans=plans))["token"]
m.check("H2 TCP pool, credential reuse, whitelisted tables, FK, types and generation")
model = dict(domain="jdbcsales", subtitle="销售分析", objects=[
    dict(name="Order", key="id", label="订单", sources=[dict(table=orders, column="ID")],
         properties=[dict(name="region", label="地区编号", type="INT", table=orders, column="REGION_ID"),
                     dict(name="amount", label="金额", type="DECIMAL", table=orders, column="AMOUNT")]),
    dict(name="Region", key="id", label="地区", sources=[dict(table=regions, column="ID")],
         properties=[dict(name="name", label="名称", type="STRING", table=regions, column="NAME")])],
    links=[dict(name="area", inverse="orders", label="所属地区", method="FOREIGN_KEY",
                cardinality="MANY_TO_ONE", foreignProperty="region",
                **{"from": "Order", "to": "Region"})])
call(base+"?publish=true&expected=0", model, "PUT")
assert call(base+"/objects/Order?property=region&value=1&offset=1")["rows"] == [
    dict(id=102, region=1, amount=125)]
assert call(base+"/objects/Order/links/area?id=101")["rows"][0]["name"] == "华南"
assert len(call(base+"/objects/Region/links/orders?id=1")["rows"]) == 2
source = call("/knowledge/sources", dict(name="订单注释", kind="POSTGRES_METADATA",
              domain="jdbcsales", dataSource="sales", enabled=True))
notes = call("/knowledge/sources/"+source["id"]+"/preview", [])
assert len(notes) == 2 and all(n["tables"] == [orders] for n in notes)
m.check("publish, query, filtering, pagination, bidirectional traversal and JDBC comments")
