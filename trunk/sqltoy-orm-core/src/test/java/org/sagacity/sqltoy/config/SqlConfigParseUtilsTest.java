package org.sagacity.sqltoy.config;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.config.model.LinkModel;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.model.MapKit;
import org.sagacity.sqltoy.utils.FileUtil;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import com.alibaba.fastjson2.JSON;

/**
 * SqlConfigParseUtils 配置解析工具的单元测试
 */
public class SqlConfigParseUtilsTest {
	private static DocumentBuilderFactory domFactory = DocumentBuilderFactory.newInstance();
	/**
	 * 定义全局日志
	 */
	protected final static Logger logger = LoggerFactory.getLogger(SqlConfigParseUtilsTest.class);

	@Test
	public void testProcessSql() {
		String sql = FileUtil.readFileAsStr("classpath:scripts/ifScriptSql.sql", "UTF-8");
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "id", "name", "status" },
				new Object[] { 1, "chen", "1" });
		System.err.println("id==null:" + JSON.toJSONString(result));

		SqlToyResult result1 = SqlConfigParseUtils.processSql(sql, new String[] { "id", "name", "status" },
				new Object[] { "1", "chen", "1" });
		System.err.println("id<>null:" + JSON.toJSONString(result1));

		SqlToyResult result2 = SqlConfigParseUtils.processSql(sql,
				MapKit.keys("id", "name", "status").values("1", "chen", "1"));
		System.err.println("id<>null:" + JSON.toJSONString(result2));
	}

	@Test
	public void testParseSql() throws Exception {
		String sqlFile = "classpath:scripts/showcase-sql.sql.xml";
		List<SqlToyConfig> result = new ArrayList<SqlToyConfig>();
		InputStream fileIS = FileUtil.getFileInputStream(sqlFile);
		domFactory.setFeature(SqlToyConstants.XML_FETURE, false);
		DocumentBuilder domBuilder = domFactory.newDocumentBuilder();
		Document doc = domBuilder.parse(fileIS);
		NodeList sqlElts = doc.getDocumentElement().getChildNodes();
		if (sqlElts == null || sqlElts.getLength() == 0)
			return;
		// 解析单个sql
		Element sqlElt;
		Node obj;
		for (int i = 0; i < sqlElts.getLength(); i++) {
			obj = sqlElts.item(i);
			if (obj.getNodeType() == Node.ELEMENT_NODE) {
				sqlElt = (Element) obj;
				result.add(SqlXMLConfigParse.parseSingleSql(sqlElt, "mysql", null));
			}
		}
		for (SqlToyConfig config : result) {
			System.err.println(config.getSql());
		}
	}

	@Test
	public void testParseShowCaseSql() throws Exception {
		String sqlFile = "classpath:scripts/showcase.sql.xml";
		List<SqlToyConfig> result = new ArrayList<SqlToyConfig>();
		InputStream fileIS = FileUtil.getFileInputStream(sqlFile);
		domFactory.setFeature(SqlToyConstants.XML_FETURE, false);
		DocumentBuilder domBuilder = domFactory.newDocumentBuilder();
		Document doc = domBuilder.parse(fileIS);
		NodeList sqlElts = doc.getDocumentElement().getChildNodes();
		if (sqlElts == null || sqlElts.getLength() == 0)
			return;
		// 解析单个sql
		Element sqlElt;
		Node obj;
		for (int i = 0; i < sqlElts.getLength(); i++) {
			obj = sqlElts.item(i);
			if (obj.getNodeType() == Node.ELEMENT_NODE) {
				sqlElt = (Element) obj;
				result.add(SqlXMLConfigParse.parseSingleSql(sqlElt, "mysql", null));
			}
		}
		for (SqlToyConfig config : result) {
			System.err.println(JSON.toJSONString(config));
		}
	}

	@Test
	public void testSqlToyConfigClone() throws Exception {
		SqlToyConfig sqltoyConfig = new SqlToyConfig("1000", "select * from table");
		LinkModel linkModel = new LinkModel();
		linkModel.setColumns(new String[] { "id", "name" });
		sqltoyConfig.setLinkModel(linkModel);

		SqlToyConfig sqltoy1 = sqltoyConfig.clone();
		LinkModel linkModel1 = new LinkModel();
		linkModel1.setColumns(new String[] { "sexType", "name" });
		sqltoy1.setLinkModel(linkModel1);
		System.err.println(JSON.toJSONString(sqltoyConfig.getLinkModel()));
		System.err.println(JSON.toJSONString(sqltoy1.getLinkModel()));
	}

	@Test
	public void testNull() throws Exception {
		String sql = "select * from table where 1=1 #[and id=:id and name like  :name] #[and status=:status]";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "id", "name", "status" },
				new Object[] { "1", "chen", "1" });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testNull1() throws Exception {
		String sql = "select * from table where #[id=:id ] #[ status=:status]";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "id", "status" },
				new Object[] { null, "1" });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testNull2() throws Exception {
		String sql = "select * from table where #[id=:id and] status=:status limit10";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "id", "status" },
				new Object[] { null, 1 });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testAllInnerNull() throws Exception {
		String sql = "select * from (select * from table where 1=1 #[and id=:id and name like :name] #[and status=:status]) left join table2 on";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "id", "name", "status" },
				new Object[] { null, null, null });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testAllNull() throws Exception {
		String sql = "select * from table where #[id=:id and name like :name] #[and status=:status]";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "id", "name", "status" },
				new Object[] { null, null, null });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testLoop() throws Exception {
		String sql = "select * from table where #[id=:id and name like :name] #[and @loop(:status,' status=':status[i]'','or')]";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "id", "name", "status" },
				new Object[] { "1", null, new Object[] { "1", "2", "3" } });
		System.err.println(JSON.toJSONString(result));
		result = SqlConfigParseUtils.processSql(sql, new String[] { "id", "name", "status" },
				new Object[] { "1", null, null });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testLoopNull() throws Exception {
		String sql = "update table set name=:name #[,@loop-full(:status,{ t2.\"status\"=:status[i]},{,})]";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "status" },
				new Object[] { "chenfenfei", new Object[] { "1", null, "3" } });
		System.err.println(JSON.toJSONString(result));

	}

	@Test
	public void testLoop1() throws Exception {
		String sql = "@loop(:cols,\":cols[i]\",\",\")";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "cols", "name" },
				new Object[] { new Object[] { "field1", "field2", "field3" }, "chen" });
		System.err.println(JSON.toJSONString(result));

	}

	@Test
	public void testLoopTsName() throws Exception {
		String sql = "select t.value \"field_2\",\r\n" + "                u.dname \"field_3\",\r\n"
				+ "                @loop(:fields,\"\r\n"
				+ "                    sum(case when field_16 = :year then :fields[i] else 0 end) \"this_:fields[i]\",\r\n"
				+ "                    sum(case when field_16 = :lastYear then :fields[i] else 0 end) \"last_:fields[i]\",\r\n"
				+ "                    sum(case when field_16 = :year then :fields[i] else 0 end) - sum(case when field_16 = :lastYear then :fields[i] else 0 end) \"sub_:fields[i]\",\r\n"
				+ "                \")\r\n" + "                field_16 \"field_16\"\r\n"
				+ "        from dm_dtab_0153\r\n" + "        left join org_unit u on u.id = field_3\r\n"
				+ "        left join tip_enum t on t.id = field_2\r\n"
				+ "        where field_16 in (:lastYear, :year)\r\n" + "            and field_17 = :period\r\n"
				+ "            group by field_16,u.dname,t.value";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql,
				new String[] { "fields", "year", "period", "lastYear" },
				new Object[] { new String[] { "name", "sex_type", "id", "birthday" }, "2022", "Q4", "2023" });
		System.err.println(result.getSql());

	}

	@Test
	public void testSecureLoopTsName() throws Exception {
		String sql = "selet * from table t1\nwhere 1=1 #[(@secure-loop(:nameList ,' t1.name like :nameList[i] ',' or '))]\n";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "nameList" },
				new Object[] { new String[] { "张三", "李四", "王二" } });
		System.err.println(result.getSql());

	}

	@Test
	public void testSecureLoopTsName1() throws Exception {
		String sql = "selet * from table t1\nwhere 1=1 #[@secure-loop(:nameList ,' t1.name like @value(:nameList[i]) and t.status=:status',' or ')]\n";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "nameList", "status" },
				new Object[] { new String[] { "张三", "李四", "王二" }, 1 });
		System.err.println(result.getSql());
		System.err.println(JSON.toJSONString(result.getParamsValue()));
	}

	@Test
	public void testSynSign() throws Exception {
		String sql = "select * from table where #[id in [arraystringconcat(name)] and id=:id ]#[and name like :name] #[and status=:status]";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "id", "name", "status" },
				new Object[] { "1", null, "1" });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testOptSign() throws Exception {
		String sql = "select * from table where #[id=id+:id ]#[and name like :name] #[and status=:status]";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "id", "name", "status" },
				new Object[] { "1", null, "1" });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testAtValue() throws Exception {
		String sql = "select * from table where 1=1 #[and id=:id] and name like @value(:name) #[and status=:status]";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "id", "name", "status" },
				new Object[] { "1", null, "1" });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testChinaParamName() throws Exception {
		String sql = "select * from table where 1=1 #[and id=:单据_编号_id] and name like @value(:name) #[and status=:status]";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "单据_编号_id", "name", "status" },
				new Object[] { "1", null, "1" });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testGetParamNames() throws Exception {
		String sql = "select * from table where a=:a1_a and status=:staff.工号_id #[and id=:单据_编号_id] and name like @value(:name.id[i]) #[and status=:status]@loop(:group.staffIds,:group.staffIds[i].id)";
		String[] result = SqlConfigParseUtils.getSqlParamsName(sql, true);
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testGetParamNamesOrder() throws Exception {
		String sql = "select * from sqltoy_staff_info where STAFF_NAME=to-date('2024-03-02 21:12:32','yyyy-MM-dd HH:mm:ss') order by :staffCode :orderWay";
		String[] result = SqlConfigParseUtils.getSqlParamsName(sql, true);
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testGetParamNames1() throws Exception {
		String sql = "select * from sqltoy_fruit_order where fruit_name = :limitList[0].fruitName or fruit_name = :limitList[1].fruit_name or fruit_name = :limitList[2]";
		String[] result = SqlConfigParseUtils.getSqlParamsName(sql, true);
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testOverSizeIn() throws Exception {
		String sql = "select * from table t where status=:status and (t.order_id not in (:oderId))";
		String[] orderIds = new String[2000];
		for (int i = 1; i <= 2000; i++) {
			orderIds[i - 1] = "" + i;
		}
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "status", "oderId" },
				new Object[] { "1", orderIds });
		System.err.println(result.getSql());
		System.err.println(result.getParamsValue().length);
	}

	@Test
	public void testMultiFieldOverSizeIn() throws Exception {
		String sql = "select * from table t where staff_name like :staffName and (id,type) in ((:ids,:types))  "
				+ "and create_time>:beginDate and status in(:status)";
		int size = 0;
		String[] orderIds = new String[size];
		String[] types = new String[size];
		for (int i = 1; i <= size; i++) {
			orderIds[i - 1] = "" + i;
		}

		for (int i = 1; i <= size; i++) {
			// orderIds[i - 1] = "" + i;
			types[i - 1] = "T" + i;
		}

		SqlToyResult result = SqlConfigParseUtils.processSql(sql,
				new String[] { "types", "ids", "status", "beginDate", "staffName" },
				new Object[] { types, orderIds, new String[] { "1", "2" }, "2022-05-01", "张" });
		System.err.println(result.getSql());
		System.err.println(result.getParamsValue().length);
		System.err.println(JSON.toJSONString(result.getParamsValue()));
	}

	@Test
	public void testOverSizeInAndDymicParam() throws Exception {
		String sql = "select * from table t where name=@value(:name) and t.@value(:field) in (:oderId)";
		String[] orderIds = new String[1100];
		for (int i = 1; i <= 1100; i++) {
			orderIds[i - 1] = "" + i;
		}
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "field", "oderId" },
				new Object[] { "chen?xf", "id", orderIds });
		System.err.println(result.getSql());
		System.err.println(result.getParamsValue().length);
	}

	@Test
	public void testOverSizeIn1() throws Exception {
		String sql = "select * from table t where concat(t.order_id,t.type) in (:oderId)";
		String[] orderIds = new String[2000];
		for (int i = 1; i <= 2000; i++) {
			orderIds[i - 1] = "" + i;
		}
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "oderId" }, new Object[] { orderIds });
		System.err.println(result.getSql());
		System.err.println(result.getParamsValue().length);
	}

	@Test
	public void testOverSizeIn3() throws Exception {
		String sql = "select * from table t where concat(t.order_id,t.type) in (?,?,?)";

		SqlToyResult result = SqlConfigParseUtils.processSql(sql, null, new Object[] { null, null, "S0003" });
		System.err.println(result.getSql());
		System.err.println(result.getParamsValue().length);
	}

	@Test
	public void testOverSizeIn4() throws Exception {
		String sql = "select * from table t where concat(t.order_id,t.type) in (:ids)";

		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "ids" },
				new Object[] { new Object[] {} });
		System.err.println(result.getSql());
		System.err.println(result.getParamsValue().length);
	}

	@Test
	public void testOverSizeIn5() throws Exception {
		String sql = "select * from table t where (t.order_id,t.type) in (?,?)";

		SqlToyResult result = SqlConfigParseUtils.processSql(sql, null, new Object[] { "S0001", "S0002" });
		System.err.println(result.getSql());
		System.err.println(result.getParamsValue().length);
	}

	@Test
	public void testOverSizeIn2() throws Exception {
		String sql = "select * from table t where 1=1 and (t.order_id||'\\('||'\\)') not in (:oderId))";
		String[] orderIds = new String[2000];
		for (int i = 1; i <= 2000; i++) {
			orderIds[i - 1] = "" + i;
		}
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "oderId" }, new Object[] { orderIds });
		System.err.println(result.getSql());
		System.err.println(result.getParamsValue().length);
	}

	public static void main(String[] args) {
		String sql = "where 1=1 and concat(t.a,t.b) ";
		int paramIndex;
		String paramName = null;
		String regex = "[\\s\\(\\)\\}\\{\\]\\[]";
		if (sql.trim().endsWith(")")) {
			String reverseSql = new StringBuilder(sql).reverse().toString();
			// "concat(a,b)" 反转后 ")b,a(tacnoc" 找到对称的(符号位置
			int symIndex = StringUtil.getSymMarkIndex(")", "(", reverseSql, 0);
			int start = sql.length() - symIndex - 1;
			paramIndex = StringUtil.matchLastIndex(sql.substring(0, start), regex) + 1;
			paramName = sql.substring(paramIndex);
		}
		System.err.println("[" + paramName + "]");
	}

	@Test
	public void testInsertSql() throws Exception {
		String sql = "insert into table (id,name,status) values(:id,:name,:status)";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "id", "name", "status" },
				new Object[] { "1", null, "1" });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testIf1() throws Exception {
		String sql = "where name=1 #[ @if(:flag||:flag1==:flagValue1||3==:flag1) and #[status=:status]]";
//		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "flag", "status" },
//				new Object[] { "1", null });
//		System.err.println(JSON.toJSONString(result));
		SqlToyResult result = SqlConfigParseUtils.processSql(SqlUtil.clearMark(sql, false),
				new String[] { "flag", "flag1", "status", "flagValue", "flagValue1" },
				new Object[] { false, "3", 1, "5", "2" });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testIfElse() throws Exception {
		String sql = "select * from table where name=1\n#[@if(:flag==1) #[and status=:status] #[and saleType is not :saleType] ]\n#[@elseif(:flag==2) and name like :name]\n#[@else and orderType=:orderType]\n";
		SqlToyResult result = SqlConfigParseUtils.processSql(SqlUtil.clearMark(sql, false),
				new String[] { "flag", "status", "name", "orderType", "saleType" },
				new Object[] { 2, 1, "陈", "SALE", null });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testInnerIfElse() throws Exception {
		String sql = "select * from table where name=1\n"
				+ "#[@if(:flag==1)\n"
				+ "    #[@if(:operateType==1) and status=:status]\n"
				+ "    #[@elseif(:operateType==2) and saleType is not :saleType]\n"
				+ "    #[@else and saleType is :saleType]\n"
				+ "]\n"
				+ "#[@elseif(:flag==2) and name like :name]\n"
				+ "#[@else and orderType=:orderType]\n";
		SqlToyResult result = SqlConfigParseUtils.processSql(SqlUtil.clearMark(sql, false),
				new String[] { "flag", "status", "name", "orderType", "saleType", "operateType" },
				new Object[] { 1, 1, "张", "SALE", null, 1 });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testInnerIfElseNUll() throws Exception {
		String sql = "select * from table where name=1\n"
				+ "#[@if(:flag==1)\n"
				+ "    #[@if(:operateType==1) and status=:status]\n"
				+ "    #[@elseif(:operateType==2) and saleType is not :saleType]\n"
				+ "    #[@else and saleType is :saleType]\n"
				+ "]\n"
				+ "#[@elseif(:flag==2) and name like :name]\n"
				+ "#[@else and orderType=:orderType]\n";
		SqlToyResult result = SqlConfigParseUtils.processSql(SqlUtil.clearMark(sql, false),
				new String[] { "flag", "status", "name", "orderType", "saleType", "operateType" },
				new Object[] { 1, 1, "张", "SALE", null, 1 });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testMultiInnerIfElse() throws Exception {
		String sql = "select * from table where 1=1\n"
				+ "#[@if(:flag==1) and status=:status\n"
				+ "    #[@if(:operateType==2) and saleType is not :saleType]\n"
				+ "    #[@else and saleType is :saleType]\n"
				+ "]\n"
				+ "#[@elseif(:flag==2) and name like :name]\n"
				+ "#[@else and orderType=:orderType]\n"
				+ "#[@if(:tenantId==4) and tenant=1]\n"
				+ "#[@elseif(:tenantId==3) and tenant=3]\n";
		SqlToyResult result = SqlConfigParseUtils.processSql(SqlUtil.clearMark(sql, false),
				new String[] { "flag", "status", "name", "orderType", "saleType", "operateType", "tenantId" },
				new Object[] { 1, 1, "张", "SALE", null, 4, 3 });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testMultiInnerIfElse1() throws Exception {
		String sql = " SELECT t0.*, 'Biz' MODEL_TYPE\n"
				+ " FROM table_0 t0\n"
				+ " WHERE EXISTS(\n"
				+ "   SELECT * FROM table_1 t1\n"
				+ "   LEFT JOIN table_2 t2 ON t2.PK_ID = t1.REF_RULE_API_ID\n"
				+ "   WHERE t1.REF_DEPEND_ID = t0.PK_ID\n"
				+ "     AND t1.DEPEND_TYPE='Biz'\n"
				+ "     #[@if(:refRuleApiId ==1) AND t1.REF_RULE_API_ID IN(:refRuleApiIds)]\n"
				+ "     #[@else AND t1.REF_RULE_API_ID = :refRuleApiId]\n"
				+ " )\n";
		Map<String, Object> paramMap = new HashMap<String, Object>();
		// paramMap.put("refRuleApiIds", new String[] {"1","2"});
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, paramMap);
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testReversIndex() throws Exception {
		String sql = "select * from table where name=1\n"
				+ "#[@if(:flag==1)\n"
				+ "    and status=1\n"
				+ "\n"
				+ "    -- 下面的都不成立，或参数都为null,前面的and status=1 会留下\n"
				+ "\n"
				+ "    #[@if(:operateType==1) and status=:status]\n"
				+ "    #[@elseif(:operateType==2) and saleType is not :saleType]\n"
				+ "    --- saleType 为null，去除\n"
				+ "    #[@else and saleType=:saleType]\n"
				+ "]\n"
				+ "#[@elseif(:flag==2) and name like :name]\n"
				+ "#[@else and orderType=:orderType]\n";
		sql = SqlUtil.clearMark(sql, false);
		System.err.println("#[@if(:flag==1) index=" + sql.indexOf("#[@if(:flag==1)"));
		System.err.println("A=" + sql.lastIndexOf("A"));
		// System.err.println(StringUtil.getSymMarkReverseIndex("#[", "]", sql,
		// sql.lastIndexOf("A")));
		System.err.println("]=" + sql.lastIndexOf("]"));
		System.err.println("else" + sql.lastIndexOf("#[@else "));
		System.err.println(StringUtil.getSymMarkReverseIndex("#[", "]", sql, sql.lastIndexOf("]") + 1));
	}

	@Test
	public void testIfElse1() throws Exception {
		String sql = "select * from table where name=1\n"
				+ "-- 非if逻辑场景下,内部动态参数为null，最终为and status=1 也要自动剔除\n"
				+ "#[and status=1 #[and type=:type] #[and orderName like :orderName] ]\n"
				+ "\n"
				+ "\n"
				+ "-- flag==1成立，因为内容存在动态参数，所以继续变成#[and status=:status]\n"
				+ "#[@if(:flag==1) and status=:status]\n"
				+ "\n"
				+ "-- 成立,因为and status=1 没有动态参数,直接拼接:  and status=1\n"
				+ "#[@if(:flag==1) and status=1 ]\n"
				+ "\n"
				+ "#[@else and status in (1,2)]\n"
				+ "\n";
		SqlToyResult result = SqlConfigParseUtils.processSql(SqlUtil.clearMark(sql, false),
				new String[] { "flag", "status", "type" }, new Object[] { 1, null, null });
		System.err.println(JSON.toJSONString(result));
	}

	@Test
	public void testOverSizeIn6() throws Exception {
		String sql = "select * from table where name=1\n#[@if(?==1) and #[status=?]]\n ";

		System.err.println("length=" + sql.length() + "lastIndex=" + sql.lastIndexOf("]"));
	}

	@Test
	public void testLike() throws Exception {
		String sql = "select * from table t where t.name ilike N:name and t.desc like :desc";

		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "desc" },
				new Object[] { "张三", "验证" });
		System.err.println(result.getSql());
		for (Object obj : result.getParamsValue()) {
			System.err.println(obj);
		}
	}

	@Test
	public void testMatchNamedParam() throws Exception {
		String[] names = new String[] { "item[0]", "item[1]", "name", "status" };
		Object[] values = SqlConfigParseUtils.matchNamedParam(names, new String[] { "item", "name", "status" },
				new Object[] { new Object[] { "1", "2" }, "chen", 1 });

		for (Object obj : values) {
			System.err.println(obj);
		}
		String property = "item[120]";
		int lastIndex = property.lastIndexOf("[");
		String key = property.substring(0, lastIndex);
		int index = Integer.parseInt(property.substring(lastIndex + 1, property.length() - 1));
		System.err.println("key=[" + key + "] index=[" + index + "]");
	}

	@Test
	public void testNullValue1() throws Exception {
		String sql = "select * from table where a=? and b=?";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, null, new Object[] { "1", null });
		System.err.println(result.getSql());

		sql = "with tmp as (select * from table1 where id=? ) update table set a=? , b=? where c.name=?";
		result = SqlConfigParseUtils.processSql(sql, null, new Object[] { null, 1, null, null });
		System.err.println(result.getSql());

		sql = "with tmp as (select * from table1 where id=? ) update table SET a=? , b=? where c.name = ?";
		result = SqlConfigParseUtils.processSql(sql, null, new Object[] { null, null, 1, null });
		System.err.println(result.getSql());

		sql = "insert table a(f1,f2,f3,f4,f5) values(?,?,?,?,?)";
		result = SqlConfigParseUtils.processSql(sql, null, new Object[] { null, 1, null, 1, null });
		System.err.println(result.getSql());
	}

	@Test
	public void testUpdateNull() throws Exception {
		String sql = "update table set t1.'field'=? where name=? and sex=?";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, null, new Object[] { null, null, null });
		System.err.println(result.getSql());
	}

	@Test
	public void testMultBlank() throws Exception {
		String sql = "select * from view_lowcode_postion where 1=1 #[@blank(:roleId) and role_id=:roleId]"
				+ "#[@blank(:id) and id=:id]";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "roleId", "id" },
				new Object[] { "a", null });
		System.err.println(result.getSql());
	}

	@Test
	public void testSplit() throws Exception {
		String sql = "select * from view_lowcode_postion where 1=1 #[@blank(:roleId) and role_id=:roleId]"
				+ "#[@blank(:id) and id=:id] and id in (@split(:idArray,int,','))";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "roleId", "id", "idArray" },
				new Object[] { "a", null, "1,2,4" });
		System.err.println(result.getSql());
		for (Object obj : result.getParamsValue()) {
			System.err.println(JSON.toJSONString(obj));
		}
	}

	@Test
	public void testMultiSplitDelimiter() {
		// 多个@split时,前一个的自定义分隔符不能泄漏给后续默认分隔符的@split(?)
		String sql = "select * from t where a in (@split(:a,';')) and b in (@split(:b))";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "a", "b" },
				new Object[] { "1;2;3", "4,5" });
		System.err.println(result.getSql());
		// :a按';'切成3个,:b按默认逗号切成2个,in展开后共5个参数
		assertEquals(5, result.getParamsValue().length);
		for (Object param : result.getParamsValue()) {
			// 若分隔符泄漏,"4,5"不会被切开而原样出现在参数中
			assertFalse("4,5".equals(param));
		}
	}

	// 如何解决@loop() 循环中存在in (:ids) ids数据超过1000的问题，用@include(:sqlScript) 来替换loop,
	@Test
	public void testDynamicInclude() throws Exception {
		// 会先变成select * from view_lowcode_postion where 1=1 and equipId1 in (:equipId1)
		// and equipId2 in (:equipId2)"
		// 当变成常规的in时候，sqltoy会自动解决in参数超过1000个的问题
		String sql = "select * from view_lowcode_postion where 1=1 @include(:sqlScript)";

		// 演示，不具体赋值，结构就是List<Object[]>
		List<Object[]> multiInArray = new ArrayList();
		Map params = new HashMap();
		// 构造sqlScript，里面包含条件参数
		String sqlScript = "";
		for (int i = 0; i < multiInArray.size(); i++) {
			sqlScript = sqlScript.concat("and emp.equipId" + i + " in (:equipId" + i + ")");
			// 动态将sqlScript里面的条件参数和值放入map
			params.put("equipId" + i, multiInArray.get(i));
		}
		params.put("sqlScript", sqlScript);

	}

	@Test
	public void testMultiLikeWithEscape() {
		// SQL含两个like条件:
		// 1. :name 的值含 _ 通配符但不含% → 应自动包裹%并转义_为\_
		// 2. :code 的值同时含%和_ → 保留%作为通配符,仅转义_为\_
		String sql = "select * from table t where t.name like :name and t.code like :code";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "code" },
				new Object[] { "张_三", "A%b_c" });

		// 验证SQL中两个like后面都追加了ESCAPE子句
		String resultSql = result.getSql();
		System.err.println(JSON.toJSONString(result));
		assertTrue(resultSql.contains("like ? ESCAPE '\\'"), "第一个like应有ESCAPE子句: " + resultSql);
		assertTrue(resultSql.indexOf("like ? ESCAPE '\\'") != resultSql.lastIndexOf("like ? ESCAPE '\\'"),
				"两个like都应有ESCAPE子句: " + resultSql);

		// 第一个like值: "张_三" → "%张\_三%" (_被转义)
		assertEquals("%张\\_三%", result.getParamsValue()[0], "不含%的值应包裹%并转义_");

		// 第二个like值: "A%b_c" → "A%b\_c" (含%时不包裹%,仅转义_)
		assertEquals("A%b\\_c", result.getParamsValue()[1], "含%时%保留为通配符,仅转义_");
	}

	@Test
	public void testLikeEscapeMysqlDialect() {
		// MySQL系列在SQL字符串字面量中将\\解释为单个\(C风格),ESCAPE子句应为'\\'
		String sql = "select * from table t where t.name like :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "张_三" },
				"mysql");
		String resultSql = result.getSql();
		assertTrue(resultSql.contains("like ? ESCAPE '\\\\'"), "MySQL方言ESCAPE子句应为两个反斜杠: " + resultSql);
	}

	@Test
	public void testLikeEscapeNonMysqlDialect() {
		// 非MySQL数据库(如Oracle)将\\视为两个字符,ESCAPE要求恰好一个字符,故应为'\'
		String sql = "select * from table t where t.name like :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "张_三" },
				"oracle");
		String resultSql = result.getSql();
		assertTrue(resultSql.contains("like ? ESCAPE '\\'"), "非MySQL方言ESCAPE子句应为一个反斜杠: " + resultSql);
	}

	@Test
	public void testLikeEscapeClickHouseDialect() {
		// clickhouse的LIKE默认转义符就是\,且v26.6之前不支持ESCAPE子句,因此不追加ESCAPE
		String sql = "select * from table t where t.name like :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "张_三" },
				"clickhouse");
		String resultSql = result.getSql();
		assertFalse(resultSql.contains("ESCAPE"), "clickhouse不应追加ESCAPE子句: " + resultSql);
		assertEquals("%张\\_三%", result.getParamsValue()[0], "clickhouse值仍按\\转义,配合默认转义符生效");
	}

	@Test
	public void testLikeEscapeImpalaDialect() {
		// impala的LIKE默认转义符就是\,且不支持ESCAPE子句,因此不追加ESCAPE
		String sql = "select * from table t where t.name like :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "张_三" },
				"impala");
		String resultSql = result.getSql();
		assertFalse(resultSql.contains("ESCAPE"), "impala不应追加ESCAPE子句: " + resultSql);
		assertEquals("%张\\_三%", result.getParamsValue()[0], "impala值仍按\\转义,配合默认转义符生效");
	}

	@Test
	public void testLikeEscapeTdengineDialect() {
		// tdengine的LIKE默认转义符就是\,且不支持ESCAPE子句,因此不追加ESCAPE
		String sql = "select * from table t where t.name like :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "张_三" },
				"tdengine");
		String resultSql = result.getSql();
		assertFalse(resultSql.contains("ESCAPE"), "tdengine不应追加ESCAPE子句: " + resultSql);
		assertEquals("%张\\_三%", result.getParamsValue()[0], "tdengine值仍按\\转义,配合默认转义符生效");
	}

	@Test
	public void testLikeNoSpecialChars() {
		// value不含_和%: 应包裹%但不产生多余转义
		String sql = "select * from table t where t.name like :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "普通文本" });
		assertEquals("%普通文本%", result.getParamsValue()[0], "无特殊字符应仅包裹%");
	}

	@Test
	public void testLikeWithPercentOnly() {
		// value只含%不含_ (如来自left-like/right-like过滤): %保留, 无_需转义
		String sql = "select * from table t where t.name like :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "张%" });
		assertEquals("张%", result.getParamsValue()[0], "仅含%时应原样保留%不额外包裹");
	}

	@Test
	public void testLikeWithEscapedPercent() {
		// 来自escapeLike过滤器的值: 用户输入的%已被转义为\%,不视为通配符
		// "abc\%def" → 应包裹%并保持%转义 → "%abc\%def%"
		String sql = "select * from table t where t.name like :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" },
				new Object[] { "abc\\%def" });
		assertEquals("%abc\\%def%", result.getParamsValue()[0], "已转义的%不应视为通配符,应包裹%并保持转义");
	}

	@Test
	public void testLikeWithLeadingPercent() {
		// 来自l-like过滤器的值: 首部%为通配符
		// "%abc" → 保留首部%通配符,不额外包裹
		String sql = "select * from table t where t.name like :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "%abc" });
		assertEquals("%abc", result.getParamsValue()[0], "首部%应保留为通配符");
	}

	@Test
	public void testLikeWithEscapedLeadingTrailingPercent() {
		// escapeLike过滤器转义了首尾的%: "\%abc\%" → 不视为通配符,应包裹%
		String sql = "select * from table t where t.name like :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" },
				new Object[] { "\\%abc\\%" });
		assertEquals("%\\%abc\\%%", result.getParamsValue()[0], "已转义的首尾%不应视为通配符");
	}

	// ==================== processLike sqlBuilder 拼接正确性测试 ====================

	@Test
	public void testMultiLikeBothNeedEscapeWithConditionBetween() {
		// 两个like都含_需ESCAPE,中间有其它条件,验证sqlBuilder正确拼接
		String sql = "select * from table t where t.name like :name and t.status=:status and t.code like :code";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "status", "code" },
				new Object[] { "张_三", "1", "A_B" });
		String resultSql = result.getSql();
		System.err.println("testMultiLikeBothNeedEscape: " + resultSql);
		// 验证两个ESCAPE子句都存在
		assertTrue(resultSql.contains("like ? ESCAPE '\\'"), "应有ESCAPE: " + resultSql);
		assertTrue(resultSql.indexOf("like ? ESCAPE '\\'") != resultSql.lastIndexOf("like ? ESCAPE '\\'"),
				"两个like都应有ESCAPE: " + resultSql);
		// 验证中间条件保留
		assertTrue(resultSql.contains("and t.status=?"), "中间条件应保留: " + resultSql);
		// 验证ESCAPE位置正确: 第一个ESCAPE在第一个like之后、and之前
		int firstEscape = resultSql.indexOf("ESCAPE");
		int secondEscape = resultSql.lastIndexOf("ESCAPE");
		assertTrue(firstEscape < secondEscape, "两个ESCAPE位置应不同");
		// 验证参数值正确
		assertEquals("%张\\_三%", result.getParamsValue()[0]);
		assertEquals("%A\\_B%", result.getParamsValue()[2]);
	}

	@Test
	public void testMultiLikeFirstNeedsEscapeSecondDoesNot() {
		// 第一个like含_需ESCAPE,第二个like无特殊字符不需要ESCAPE
		String sql = "select * from table t where t.name like :name and t.code like :code";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "code" },
				new Object[] { "张_三", "普通文本" });
		String resultSql = result.getSql();
		System.err.println("testFirstEscSecondNot: " + resultSql);
		// 只应有一个ESCAPE子句
		assertEquals(1, countOccurrences(resultSql, "ESCAPE"), "只应有一个ESCAPE: " + resultSql);
		// ESCAPE应在第一个like后面
		int escapeIdx = resultSql.indexOf("ESCAPE");
		int firstLikeIdx = resultSql.indexOf("like ?");
		int secondLikeIdx = resultSql.indexOf("like ?", firstLikeIdx + 1);
		assertTrue(escapeIdx > firstLikeIdx && escapeIdx < secondLikeIdx, "ESCAPE应在第一个like后、第二个like前: " + resultSql);
		// 第二个like后不应有ESCAPE
		String afterSecondLike = resultSql.substring(secondLikeIdx);
		assertFalse(afterSecondLike.contains("ESCAPE"), "第二个like后不应有ESCAPE: " + resultSql);
		// 验证参数值
		assertEquals("%张\\_三%", result.getParamsValue()[0]);
		assertEquals("%普通文本%", result.getParamsValue()[1]);
	}

	@Test
	public void testMultiLikeFirstDoesNotNeedEscapeSecondDoes() {
		// 关键场景: 第一个like无特殊字符不产生ESCAPE, 第二个like含_需要ESCAPE
		// 此场景验证sqlBuilder的lastEnd=0时正确拼接整段SQL
		String sql = "select * from table t where t.name like :name and t.code like :code";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "code" },
				new Object[] { "普通文本", "A_B" });
		String resultSql = result.getSql();
		System.err.println("testFirstNotSecondEsc: " + resultSql);
		// 只应有一个ESCAPE子句
		assertEquals(1, countOccurrences(resultSql, "ESCAPE"), "只应有一个ESCAPE: " + resultSql);
		// ESCAPE应在第二个like后面,不在第一个like后面
		int firstLikeIdx = resultSql.indexOf("like ?");
		int secondLikeIdx = resultSql.indexOf("like ?", firstLikeIdx + 1);
		int escapeIdx = resultSql.indexOf("ESCAPE");
		assertTrue(escapeIdx > secondLikeIdx, "ESCAPE应在第二个like后: " + resultSql);
		// 第一个like后不应有ESCAPE
		String afterFirstLike = resultSql.substring(firstLikeIdx, secondLikeIdx);
		assertFalse(afterFirstLike.contains("ESCAPE"), "第一个like后不应有ESCAPE: " + resultSql);
		// 验证SQL完整性和顺序
		assertTrue(resultSql.contains("where t.name like ?"), "第一个like应保留: " + resultSql);
		assertTrue(resultSql.contains("and t.code like ?"), "第二个like应保留: " + resultSql);
		// 验证参数值
		assertEquals("%普通文本%", result.getParamsValue()[0]);
		assertEquals("%A\\_B%", result.getParamsValue()[1]);
	}

	@Test
	public void testThreeLikesMixedEscapePattern() {
		// 三个like: 需要、不需要、需要 — 验证中间不需ESCAPE的like在sqlBuilder拼接中不丢失
		String sql = "select * from table t where t.a like :a and t.b like :b and t.c like :c order by t.id";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "a", "b", "c" },
				new Object[] { "x_y", "hello", "z_w" });
		String resultSql = result.getSql();
		System.err.println("testThreeLikesMixed: " + resultSql);
		// 应有两个ESCAPE子句(第一个和第三个like)
		assertEquals(2, countOccurrences(resultSql, "ESCAPE"), "应有2个ESCAPE: " + resultSql);
		// 验证三个like都存在
		assertTrue(resultSql.contains("t.a like ?"), "第一个like应保留: " + resultSql);
		assertTrue(resultSql.contains("t.b like ?"), "第二个like应保留: " + resultSql);
		assertTrue(resultSql.contains("t.c like ?"), "第三个like应保留: " + resultSql);
		// 验证order by保留
		assertTrue(resultSql.contains("order by t.id"), "order by应保留: " + resultSql);
		// 验证第二个like后无ESCAPE
		int bLikeEnd = resultSql.indexOf("t.b like ?");
		int cLikeStart = resultSql.indexOf("t.c like ?");
		String betweenBAndC = resultSql.substring(bLikeEnd, cLikeStart);
		assertFalse(betweenBAndC.contains("ESCAPE"), "第二个like和第三个like之间不应有ESCAPE: " + resultSql);
		// 验证参数值
		assertEquals("%x\\_y%", result.getParamsValue()[0]);
		assertEquals("%hello%", result.getParamsValue()[1]);
		assertEquals("%z\\_w%", result.getParamsValue()[2]);
	}

	@Test
	public void testThreeLikesFirstAndThirdNoEscape() {
		// 三个like: 不需要、需要、不需要 — 验证首尾无ESCAPE时sqlBuilder正确
		String sql = "select * from table t where t.a like :a and t.b like :b and t.c like :c";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "a", "b", "c" },
				new Object[] { "hello", "x_y", "world" });
		String resultSql = result.getSql();
		System.err.println("testThreeFirstThirdNoEsc: " + resultSql);
		assertEquals(1, countOccurrences(resultSql, "ESCAPE"), "只有中间like需要ESCAPE: " + resultSql);
		// ESCAPE应在第二个like后面
		int escapeIdx = resultSql.indexOf("ESCAPE");
		int bLikeIdx = resultSql.indexOf("t.b like ?");
		assertTrue(escapeIdx > bLikeIdx, "ESCAPE应在第二个like后: " + resultSql);
		// 第一个like后无ESCAPE
		int aLikeIdx = resultSql.indexOf("t.a like ?");
		int bLikeIdxFromA = resultSql.indexOf("t.b like ?", aLikeIdx);
		assertFalse(resultSql.substring(aLikeIdx, bLikeIdxFromA).contains("ESCAPE"), "第一个like后不应有ESCAPE: " + resultSql);
		// 第三个like后无ESCAPE
		int cLikeIdx = resultSql.indexOf("t.c like ?");
		assertFalse(resultSql.substring(cLikeIdx).contains("ESCAPE"), "第三个like后不应有ESCAPE: " + resultSql);
	}

	@Test
	public void testLikeWithNullValueBetweenNonEmptyLikes() {
		// 中间like参数为null(continue跳过), 前后like需要ESCAPE
		// 验证null like对应的?在SQL中保留,后续like的ESCAPE正确追加
		String sql = "select * from table t where t.a like :a and t.b like :b and t.c like :c";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "a", "b", "c" },
				new Object[] { "x_y", null, "z_w" });
		String resultSql = result.getSql();
		System.err.println("testLikeNullBetween: " + resultSql);
		// 前后两个like需要ESCAPE
		assertEquals(2, countOccurrences(resultSql, "ESCAPE"), "前后like需ESCAPE: " + resultSql);
		// 三个like的?都应保留(null的?会由replaceNull处理)
		assertTrue(resultSql.contains("t.a like ?"), "第一个like保留: " + resultSql);
		assertTrue(resultSql.contains("t.b like null"), "null的like变为null: " + resultSql);
		assertTrue(resultSql.contains("t.c like ?"), "第三个like保留: " + resultSql);
	}

	@Test
	public void testSingleLikeNoEscapeNoModification() {
		// 单个like无特殊字符: sqlBuilder不会创建,SQL不应被修改
		String sql = "select * from table t where t.name like :name order by t.id";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "普通文本" });
		String resultSql = result.getSql();
		System.err.println("testSingleNoEsc: " + resultSql);
		assertFalse(resultSql.contains("ESCAPE"), "无特殊字符不应有ESCAPE: " + resultSql);
		assertTrue(resultSql.contains("like ?"), "like应保留: " + resultSql);
		assertTrue(resultSql.contains("order by t.id"), "order by应保留: " + resultSql);
		assertEquals("%普通文本%", result.getParamsValue()[0]);
	}

	@Test
	public void testLikeAtSqlEndNoTail() {
		// like在SQL最末尾,后面无任何SQL,验证ESCAPE正确追加且无多余字符
		String sql = "select * from table t where t.name like :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "x_y" });
		String resultSql = result.getSql();
		System.err.println("testLikeAtEnd: " + resultSql);
		assertTrue(resultSql.trim().endsWith("ESCAPE '\\'"), "应以ESCAPE结尾: " + resultSql);
		assertEquals("%x\\_y%", result.getParamsValue()[0]);
	}

	@Test
	public void testLikeWithOrderByAfter() {
		// like后面跟order by,验证ESCAPE插入在like和order by之间
		String sql = "select * from table t where t.name like :name order by t.id desc";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "x_y" });
		String resultSql = result.getSql();
		System.err.println("testLikeWithOrderBy: " + resultSql);
		assertTrue(resultSql.contains("like ? ESCAPE '\\'"), "ESCAPE应在like后: " + resultSql);
		assertTrue(resultSql.contains("order by t.id desc"), "order by应保留: " + resultSql);
		// ESCAPE在order by之前
		int escapeIdx = resultSql.indexOf("ESCAPE");
		int orderByIdx = resultSql.indexOf("order by");
		assertTrue(escapeIdx < orderByIdx, "ESCAPE应在order by之前: " + resultSql);
	}

	@Test
	public void testAllLikesNoEscapeFullSqlIntact() {
		// 两个like都无特殊字符,验证SQL完全不变(无ESCAPE)
		String sql = "select * from table t where t.name like :name and t.status=:status and t.code like :code order by t.id";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "status", "code" },
				new Object[] { "hello", "1", "world" });
		String resultSql = result.getSql();
		System.err.println("testAllNoEsc: " + resultSql);
		assertFalse(resultSql.contains("ESCAPE"), "无特殊字符不应有ESCAPE: " + resultSql);
		assertTrue(resultSql.contains("t.name like ?"), "第一个like保留: " + resultSql);
		assertTrue(resultSql.contains("t.code like ?"), "第二个like保留: " + resultSql);
		assertTrue(resultSql.contains("and t.status=?"), "中间条件保留: " + resultSql);
		assertTrue(resultSql.contains("order by t.id"), "order by保留: " + resultSql);
		assertEquals("%hello%", result.getParamsValue()[0]);
		assertEquals("%world%", result.getParamsValue()[2]);
	}

	@Test
	public void testLikeWithBackslashInValue() {
		// 值中包含反斜杠\本身: escapeLikeValue会将其转义为\\,因此需要ESCAPE
		String sql = "select * from table t where t.path like :path";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "path" }, new Object[] { "C:\\data" });
		String resultSql = result.getSql();
		System.err.println("testLikeBackslash: " + resultSql);
		assertTrue(resultSql.contains("ESCAPE"), "值含\\应有ESCAPE: " + resultSql);
		// escapeLikeValue将\转义为\\,再包裹%
		assertEquals("%C:\\\\data%", result.getParamsValue()[0]);
	}

	@Test
	public void testLikeWithPercentAndUnderscore() {
		// 值同时含%和_且%不在首尾: 整体包裹%并转义内部的%和_
		String sql = "select * from table t where t.name like :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" },
				new Object[] { "50%off_sale" });
		String resultSql = result.getSql();
		System.err.println("testLikePctAndUnder: " + resultSql);
		assertTrue(resultSql.contains("ESCAPE"), "含%和_应有ESCAPE: " + resultSql);
		assertEquals("50%off\\_sale", result.getParamsValue()[0]);
	}

	@Test
	public void testMultiLikeWithInConditionBetween() {
		// like和in条件混合: 验证in条件不影响like的ESCAPE拼接
		String sql = "select * from table t where t.name like :name and t.id in (:ids) and t.code like :code";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "ids", "code" },
				new Object[] { "张_三", new Object[] { 1, 2, 3 }, "A_B" });
		String resultSql = result.getSql();
		System.err.println("testLikeWithIn: " + resultSql);
		assertEquals(2, countOccurrences(resultSql, "ESCAPE"), "两个like都需要ESCAPE: " + resultSql);
		assertTrue(resultSql.contains("in (?,?,?)"), "in条件应正确展开: " + resultSql);
		// ESCAPE在in条件前后各一个
		int firstEsc = resultSql.indexOf("ESCAPE");
		int inIdx = resultSql.indexOf("in (");
		int secondEsc = resultSql.lastIndexOf("ESCAPE");
		assertTrue(firstEsc < inIdx, "第一个ESCAPE应在in之前: " + resultSql);
		assertTrue(secondEsc > inIdx, "第二个ESCAPE应在in之后: " + resultSql);
	}

	@Test
	public void testLikeWithDynamicNullCondition() {
		// #[动态条件]含like, 条件不满足时整个#[]被剔除,验证不影响其它like
		String sql = "select * from table t where 1=1 #[and t.name like :name] and t.code like :code";
		// name为null → #[and t.name like :name]被剔除
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "code" },
				new Object[] { null, "A_B" });
		String resultSql = result.getSql();
		System.err.println("testLikeDynNull: " + resultSql);
		// #[and t.name like :name]应被剔除(因为name=null)
		assertFalse(resultSql.contains("t.name like"), "name为null时like应被剔除: " + resultSql);
		// 第二个like保留且有ESCAPE
		assertTrue(resultSql.contains("t.code like ?"), "code的like应保留: " + resultSql);
		assertEquals(1, countOccurrences(resultSql, "ESCAPE"), "只有code的like需ESCAPE: " + resultSql);
	}

	@Test
	public void testThreeLikesAllNeedEscapeWithVariousConditions() {
		// 三个like都需ESCAPE,中间穿插=条件和in条件
		String sql = "select * from table t where t.a like :a and t.status=:status and t.b like :b and t.type in (:types) and t.c like :c order by t.id";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "a", "status", "b", "types", "c" },
				new Object[] { "x_y", "1", "m_n", new Object[] { "A", "B" }, "p_q" });
		String resultSql = result.getSql();
		System.err.println("testThreeAllEsc: " + resultSql);
		assertEquals(3, countOccurrences(resultSql, "ESCAPE"), "三个like都需ESCAPE: " + resultSql);
		assertTrue(resultSql.contains("and t.status=?"), "等号条件保留: " + resultSql);
		assertTrue(resultSql.contains("in (?,?)"), "in条件展开: " + resultSql);
		assertTrue(resultSql.contains("order by t.id"), "order by保留: " + resultSql);
		// 验证三个ESCAPE按顺序排列
		int esc1 = resultSql.indexOf("ESCAPE");
		int esc2 = resultSql.indexOf("ESCAPE", esc1 + 1);
		int esc3 = resultSql.indexOf("ESCAPE", esc2 + 1);
		assertTrue(esc1 < esc2 && esc2 < esc3, "三个ESCAPE应按顺序: " + resultSql);
	}

	@Test
	public void testIlikePattern() {
		// PostgreSQL ilike模式
		String sql = "select * from table t where t.name ilike :name";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "x_y" });
		String resultSql = result.getSql();
		System.err.println("testIlike: " + resultSql);
		assertTrue(resultSql.contains("ilike ?"), "ilike应匹配: " + resultSql);
		assertTrue(resultSql.contains("ESCAPE"), "ilike含_应有ESCAPE: " + resultSql);
		assertEquals("%x\\_y%", result.getParamsValue()[0]);
	}

	@Test
	public void testLikeAlreadyHasEscapeClause() {
		// SQL中like后面已有ESCAPE子句,不应重复追加
		String sql = "select * from table t where t.name like :name escape '\\'";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "x_y" });
		String resultSql = result.getSql();
		System.err.println("testExistingEscape: " + resultSql);
		// 原有的escape应保留,不额外追加
		assertEquals(1, countOccurrences(resultSql.toLowerCase(), "escape"), "不应重复ESCAPE: " + resultSql);
		assertEquals("%x\\_y%", result.getParamsValue()[0], "已有ESCAPE子句时参数值仍应被转义");
	}

	/**
	 * 统计字符串中出现某子串的次数
	 */
	private int countOccurrences(String str, String sub) {
		int count = 0;
		int idx = 0;
		while ((idx = str.indexOf(sub, idx)) != -1) {
			count++;
			idx += sub.length();
		}
		return count;
	}

	@Test
	public void testLikeAlreadyHasEscapeNoSpecialChar() {
		String sql = "select * from table t where t.name like :name escape '\\'";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "普通文本" });
		String resultSql = result.getSql();
		System.err.println("testExistingEscNoSpecial: " + resultSql);
		assertEquals(1, countOccurrences(resultSql.toLowerCase(), "escape"), "只保留原有ESCAPE: " + resultSql);
		assertEquals("%普通文本%", result.getParamsValue()[0], "无特殊字符仍包裹%");
	}

	@Test
	public void testLikeAlreadyHasEscapeWithPercent() {
		String sql = "select * from table t where t.name like :name escape '\\'";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "%abc_def" });
		String resultSql = result.getSql();
		System.err.println("testExistingEscPct: " + resultSql);
		assertEquals(1, countOccurrences(resultSql.toLowerCase(), "escape"), "不重复ESCAPE: " + resultSql);
		assertEquals("%abc\\_def", result.getParamsValue()[0], "%保留,_转义");
	}

	@Test
	public void testLikeAlreadyHasEscapeMysqlDialect() {
		String sql = "select * from table t where t.name like :name escape '\\\\'";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "x_y" },
				"mysql");
		String resultSql = result.getSql();
		System.err.println("testExistingEscMysql: " + resultSql);
		assertEquals(1, countOccurrences(resultSql.toLowerCase(), "escape"), "MySQL不重复ESCAPE: " + resultSql);
		assertEquals("%x\\_y%", result.getParamsValue()[0], "MySQL方言参数值仍应转义");
	}

	@Test
	public void testMultiLikeFirstHasEscapeSecondDoesNot() {
		String sql = "select * from table t where t.name like :name escape '\\' and t.code like :code";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "code" },
				new Object[] { "x_y", "A_B" });
		String resultSql = result.getSql();
		System.err.println("testFirstHasEscSecondNot: " + resultSql);
		assertEquals(2, countOccurrences(resultSql.toLowerCase(), "escape"), "第一个原有+第二个追加=2个ESCAPE: " + resultSql);
		assertEquals("%x\\_y%", result.getParamsValue()[0], "第一个参数值转义");
		assertEquals("%A\\_B%", result.getParamsValue()[1], "第二个参数值转义");
	}

	@Test
	public void testMultiLikeFirstNoEscapeSecondHasEscape() {
		String sql = "select * from table t where t.name like :name and t.code like :code escape '\\'";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "code" },
				new Object[] { "x_y", "A_B" });
		String resultSql = result.getSql();
		System.err.println("testFirstNoSecondHasEsc: " + resultSql);
		assertEquals(2, countOccurrences(resultSql.toLowerCase(), "escape"), "第一个追加+第二个原有=2个ESCAPE: " + resultSql);
		assertEquals("%x\\_y%", result.getParamsValue()[0]);
		assertEquals("%A\\_B%", result.getParamsValue()[1]);
	}

	@Test
	public void testMultiLikeBothHaveEscapeClause() {
		String sql = "select * from table t where t.name like :name escape '\\' and t.code like :code escape '\\'";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name", "code" },
				new Object[] { "x_y", "A_B" });
		String resultSql = result.getSql();
		System.err.println("testBothHaveEsc: " + resultSql);
		assertEquals(2, countOccurrences(resultSql.toLowerCase(), "escape"), "两个原有ESCAPE,不重复: " + resultSql);
		assertEquals("%x\\_y%", result.getParamsValue()[0]);
		assertEquals("%A\\_B%", result.getParamsValue()[1]);
	}

	@Test
	public void testLikeAlreadyHasEscapeUppercase() {
		String sql = "select * from table t where t.name like :name ESCAPE '\\'";
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "name" }, new Object[] { "x_y" });
		String resultSql = result.getSql();
		System.err.println("testUppercaseEsc: " + resultSql);
		assertEquals(1, countOccurrences(resultSql.toLowerCase(), "escape"), "大写ESCAPE不重复: " + resultSql);
		assertEquals("%x\\_y%", result.getParamsValue()[0]);
	}
}
