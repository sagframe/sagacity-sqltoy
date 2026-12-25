package org.sagacity.sqltoy.plugins.ddl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Types;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.model.ColumnMeta;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * DDLUtils.convertType方言类型映射矩阵:覆盖核心jdbc类型在主要库族的DDL类型名,
 * 以及nativeType(JSON/BSON)直通与BSON在非PG族的JSON降级。
 */
public class DDLConvertTypeMatrixTest {

	private static ColumnMeta col(int dataType) {
		ColumnMeta col = new ColumnMeta();
		col.setDataType(dataType);
		return col;
	}

	private static ColumnMeta colNative(int dataType, String nativeType) {
		ColumnMeta col = col(dataType);
		col.setNativeType(nativeType);
		return col;
	}

	@Test
	public void bigintMapping() {
		assertEquals("NUMBER", DDLUtils.convertType(col(Types.BIGINT), DBType.ORACLE), "oracle bigint→NUMBER");
		assertEquals("NUMBER", DDLUtils.convertType(col(Types.BIGINT), DBType.DM), "dm bigint→NUMBER");
		assertEquals("NUMBER", DDLUtils.convertType(col(Types.BIGINT), DBType.OCEANBASE),
				"oceanbase(oracle 模式) bigint→NUMBER");
		assertEquals("BIGINT", DDLUtils.convertType(col(Types.BIGINT), DBType.MYSQL), "mysql bigint→BIGINT");
		assertEquals("BIGINT", DDLUtils.convertType(col(Types.BIGINT), DBType.POSTGRESQL), "pg bigint→BIGINT");
	}

	@Test
	public void varcharMapping() {
		// update 2026-9-15 实际实现:oracle varchar原样VARCHAR(长度由setLength阶段处理),非VARCHAR2
		assertEquals("VARCHAR", DDLUtils.convertType(col(Types.VARCHAR), DBType.ORACLE), "oracle varchar→VARCHAR");
		assertEquals("VARCHAR", DDLUtils.convertType(col(Types.VARCHAR), DBType.MYSQL), "mysql varchar→VARCHAR");
		assertEquals("VARCHAR", DDLUtils.convertType(col(Types.VARCHAR), DBType.POSTGRESQL), "pg varchar→VARCHAR");
		// update 2026-11-22 sqlserver unicode:VARCHAR非unicode码页致中文乱码("????"),默认NVARCHAR(真库A/B实证)
		assertEquals("NVARCHAR", DDLUtils.convertType(col(Types.VARCHAR), DBType.SQLSERVER), "sqlserver varchar→NVARCHAR");
		assertEquals("NVARCHAR", DDLUtils.convertType(col(Types.NVARCHAR), DBType.SQLSERVER), "sqlserver nvarchar→NVARCHAR");
	}

	@Test
	public void nativeTypeJsonPassThroughWithHanaFallback() {
		assertEquals("JSON", DDLUtils.convertType(colNative(Types.VARCHAR, "JSON"), DBType.MYSQL), "mysql json");
		assertEquals("NCLOB", DDLUtils.convertType(colNative(Types.VARCHAR, "JSON"), DBType.HANA),
				"hana无原生json列,降级NCLOB");
	}

	@Test
	public void timestampMappingAcrossFamilies() {
		String ts = DDLUtils.convertType(col(Types.TIMESTAMP), DBType.ORACLE);
		assertTrue(ts != null && !ts.isEmpty(), "oracle timestamp映射非空: " + ts);
		String mysqlTs = DDLUtils.convertType(col(Types.TIMESTAMP), DBType.MYSQL);
		assertTrue(mysqlTs != null && !mysqlTs.isEmpty(), "mysql timestamp映射非空: " + mysqlTs);
	}

	@Test
	public void clobAndBlobMapping() {
		String oracleClob = DDLUtils.convertType(col(Types.CLOB), DBType.ORACLE);
		assertTrue(oracleClob.toUpperCase().contains("CLOB"), "oracle clob: " + oracleClob);
		String mysqlText = DDLUtils.convertType(col(Types.CLOB), DBType.MYSQL);
		assertTrue(mysqlText.toUpperCase().contains("TEXT") || mysqlText.toUpperCase().contains("LONGTEXT"),
				"mysql clob→TEXT族: " + mysqlText);
	}

	@Test
	public void oceanBaseFollowsOracleDdlTypes() {
		assertEquals("INTEGER", DDLUtils.convertType(col(Types.BOOLEAN), DBType.OCEANBASE),
				"oceanbase(oracle 模式) boolean→INTEGER");
		assertEquals("BINARY_DOUBLE", DDLUtils.convertType(col(Types.DOUBLE), DBType.OCEANBASE),
				"oceanbase(oracle 模式) double→BINARY_DOUBLE");
		assertEquals("CLOB", DDLUtils.convertType(col(Types.CLOB), DBType.OCEANBASE),
				"oceanbase(oracle 模式) clob→CLOB");
	}

	private static ColumnMeta colVec(int size) {
		ColumnMeta col = col(org.sagacity.sqltoy.model.JdbcTypes.VECTOR);
		col.setColumnSize(size);
		return col;
	}

	@Test
	public void vectorNativeDimensionSingleSuffixAndUnboundedSentinel() {
		// update 2026-11-22 回退glm5.3的openGauss系/kingbase VECTOR→VARCHAR承载半截改动后,VECTOR列
		// 回归原生vector类型族(与dialect insert-wrap/merge-cast的cast(? as vector)链路一致):
		// gaussdb/vastbase为FLOATVECTOR,其余pg内核系(openGauss/mogdb/stardb/oscar/kingbase/pg)为VECTOR。
		// 维度(columnSize)有效时单(n)后缀;0维度与无界哨兵Integer.MAX_VALUE(pgvector经JDBC取到的
		// COLUMN_SIZE)均渲染裸类型名,绝不挂双维度或哨兵维度(此前glm5.3 VARCHAR承载拼出VARCHAR(n)(n)非法)
		for (int dbType : new int[] { DBType.OPENGAUSS, DBType.MOGDB, DBType.STARDB, DBType.OSCAR, DBType.KINGBASE,
				DBType.POSTGRESQL }) {
			assertEquals("VECTOR(3)", DDLUtils.convertType(colVec(3), dbType), "pg内核系vector单维度,dbType=" + dbType);
			assertEquals("VECTOR", DDLUtils.convertType(colVec(0), dbType), "0维度裸vector,dbType=" + dbType);
			assertEquals("VECTOR", DDLUtils.convertType(colVec(Integer.MAX_VALUE), dbType),
					"无界哨兵裸vector,dbType=" + dbType);
		}
		assertEquals("FLOATVECTOR(3)", DDLUtils.convertType(colVec(3), DBType.GAUSSDB), "gaussdb floatvector单维度");
		assertEquals("FLOATVECTOR(3)", DDLUtils.convertType(colVec(3), DBType.VASTBASE), "vastbase floatvector单维度");
		assertEquals("FLOATVECTOR", DDLUtils.convertType(colVec(Integer.MAX_VALUE), DBType.GAUSSDB),
				"gaussdb无界哨兵裸floatvector");
	}

	@Test
	public void longVarcharMysqlNativeTypeHonoredOthersTranslated() {
		// update 2026-11-22 LONGVARCHAR归并CLOB家族(db2无TEXT类型真库-204修复)后,mysql协议系目标须保留
		// 源nativeType(longtext/mediumtext),否则longtext降级TEXT(64KB上限)截断大文本;其余目标翻译为
		// CLOB/NCLOB/TEXT。CLOB/NCLOB自身行为不受影响(仅LONGVARCHAR按getDataType隔离透传nativeType)
		ColumnMeta lv = colNative(Types.LONGVARCHAR, "longtext");
		assertEquals("longtext", DDLUtils.convertType(lv, DBType.MYSQL), "mysql保留longtext精度");
		assertEquals("longtext", DDLUtils.convertType(lv, DBType.MYSQL57), "mysql57保留longtext精度");
		assertEquals("longtext", DDLUtils.convertType(lv, DBType.TIDB), "tidb保留longtext精度");
		assertEquals("CLOB", DDLUtils.convertType(lv, DBType.DB2), "db2无TEXT/longtext,翻译CLOB(避免-204)");
		assertEquals("CLOB", DDLUtils.convertType(lv, DBType.ORACLE), "oracle翻译CLOB");
		assertEquals("NCLOB", DDLUtils.convertType(lv, DBType.HANA), "hana翻译NCLOB");
		assertEquals("TEXT", DDLUtils.convertType(lv, DBType.POSTGRESQL), "pg翻译TEXT");
		assertEquals("TEXT", DDLUtils.convertType(colNative(Types.CLOB, "longtext"), DBType.MYSQL),
				"CLOB行为不变,mysql仍TEXT(不透传nativeType)");
	}

	/**
	 * update 2026-11-22 复查修复批次回归锁死:①json/jsonb精度以nativeType词面为准(此前type优先导致
	 * jsonb被静默降级为json);②显式标量jdbcType优先于数组组件类型推断(与wrapSelectFields的jdbcType
	 * 优先链统一,避免List<String>+type=CLOB被改成varchar[]、String[]+type=VARCHAR与merge cast相反);
	 * ③UUID族/type=UUID尊重显式nativeType(BINARY(16)等紧凑承载);④HANA保留原生TINYINT且不追加显示宽度
	 */
	@Test
	public void fixBatchJsonPrecisionScalarPriorityUuidAndHanaTinyint() {
		// ① jsonb精度:显式type与nativeType词面冲突时以nativeType为准(与specialCastType同口径)
		assertEquals("jsonb",
				DDLUtils.convertType(colNative(org.sagacity.sqltoy.model.JdbcTypes.JSON, "jsonb"), DBType.POSTGRESQL),
				"type=JSON+nativeType=jsonb须保jsonb(此前降级json)");
		assertEquals("json",
				DDLUtils.convertType(colNative(org.sagacity.sqltoy.model.JdbcTypes.JSONB, "json"), DBType.POSTGRESQL),
				"type=JSONB+nativeType=json须保json(此前升级jsonb)");
		assertEquals("json",
				DDLUtils.convertType(colNative(org.sagacity.sqltoy.model.JdbcTypes.JSON, null), DBType.POSTGRESQL));
		assertEquals("jsonb",
				DDLUtils.convertType(colNative(org.sagacity.sqltoy.model.JdbcTypes.JSONB, null), DBType.POSTGRESQL));

		// ② 显式标量jdbcType优先于组件推断
		ColumnMeta clobList = new ColumnMeta();
		clobList.setDataType(Types.CLOB);
		clobList.setArrayComponentType("java.lang.String");
		assertEquals("TEXT", DDLUtils.convertType(clobList, DBType.POSTGRESQL),
				"List<String>+type=CLOB须保CLOB族(此前被改成varchar[])");
		ColumnMeta varcharArr = new ColumnMeta();
		varcharArr.setDataType(Types.VARCHAR);
		varcharArr.setColumnSize(100);
		varcharArr.setArrayComponentType("java.lang.String");
		assertEquals("VARCHAR(100)", DDLUtils.convertType(varcharArr, DBType.POSTGRESQL),
				"String[]+type=VARCHAR须与merge cast的cast(? as VARCHAR(100))一致(此前生成varchar[])");
		assertEquals("VARCHAR(100)", DDLUtils.convertType(varcharArr, DBType.H2));

		// ③ uuid族显式nativeType优先
		assertEquals("BINARY(16)", DDLUtils.convertType(
				colNative(org.sagacity.sqltoy.model.JdbcTypes.UUID, "BINARY(16)"), DBType.MYSQL),
				"uuid紧凑承载BINARY(16)须原样保留(此前强制VARCHAR(36))");
		assertEquals("VARCHAR(36)",
				DDLUtils.convertType(colNative(org.sagacity.sqltoy.model.JdbcTypes.UUID, "uuid"), DBType.MYSQL));

		// ④ HANA TINYINT原生,且不追加mysql式显示宽度
		assertEquals("TINYINT", DDLUtils.convertType(col(Types.TINYINT), DBType.HANA));
		ColumnMeta tiny8 = col(Types.TINYINT);
		tiny8.setColumnSize(8);
		assertEquals("TINYINT", DDLUtils.convertType(tiny8, DBType.HANA), "hana不接受TINYINT(n)");
		assertEquals("SMALLINT", DDLUtils.convertType(col(Types.TINYINT), DBType.POSTGRESQL), "pg无tinyint");
	}

	/**
	 * update 2026-11-22 TIMESTAMP_WITH_TIMEZONE 方言分派:此前H2漏落"TIMESTAMP"丢时区(仅存墙钟,
	 * 读回按JVM时区补齐),与merge cast的cast(? as TIMESTAMP WITH TIME ZONE)口径不一致;
	 * H2原生支持该类型且能完整保留偏移(真库+09:00往返实证)
	 */
	@Test
	public void timestampWithTimezoneDdlDispatch() {
		assertEquals("TIMESTAMP WITH TIME ZONE", DDLUtils.convertType(col(Types.TIMESTAMP_WITH_TIMEZONE), DBType.H2),
				"h2 2014须原生TIMESTAMP WITH TIME ZONE");
		assertEquals("TIMESTAMP WITH TIME ZONE",
				DDLUtils.convertType(col(Types.TIMESTAMP_WITH_TIMEZONE), DBType.POSTGRESQL));
		assertEquals("TIMESTAMP WITH TIME ZONE", DDLUtils.convertType(col(Types.TIMESTAMP_WITH_TIMEZONE), DBType.DM));
		assertEquals("DATETIMEOFFSET", DDLUtils.convertType(col(Types.TIMESTAMP_WITH_TIMEZONE), DBType.SQLSERVER));
		// db2无该类型,承载TIMESTAMP(绑定时已toLocalDateTime,真库实证)
		assertEquals("TIMESTAMP", DDLUtils.convertType(col(Types.TIMESTAMP_WITH_TIMEZONE), DBType.DB2));
	}

	/**
	 * update 2026-11-22 sqlserver VARCHAR→NVARCHAR 的长度上限回归锁死:sqlserver NVARCHAR 上限4000,
	 * varchar源列(length=8000)直接拼 NVARCHAR(8000) 建表报
	 * "The size (8000) given to the parameter ... exceeds the maximum allowed (4000)"(真库实证),
	 * 超出上限改按 NVARCHAR(MAX) 承载,4000及以内沿用长度
	 */
	@Test
	public void sqlserverNvarcharLengthCap() {
		ColumnMeta v50 = col(Types.VARCHAR);
		v50.setColumnSize(50);
		assertEquals("NVARCHAR(50)", DDLUtils.convertType(v50, DBType.SQLSERVER), "常规长度保留");
		ColumnMeta v4000 = col(Types.VARCHAR);
		v4000.setColumnSize(4000);
		assertEquals("NVARCHAR(4000)", DDLUtils.convertType(v4000, DBType.SQLSERVER), "4000为NVARCHAR上限");
		ColumnMeta v8000 = col(Types.VARCHAR);
		v8000.setColumnSize(8000);
		assertEquals("NVARCHAR(MAX)", DDLUtils.convertType(v8000, DBType.SQLSERVER), "超上限按MAX承载");
		ColumnMeta nv8000 = col(Types.NVARCHAR);
		nv8000.setColumnSize(8000);
		assertEquals("NVARCHAR(MAX)", DDLUtils.convertType(nv8000, DBType.SQLSERVER), "NVARCHAR超上限同样MAX");
		// 其它库不受影响
		ColumnMeta pg8000 = col(Types.VARCHAR);
		pg8000.setColumnSize(8000);
		assertEquals("VARCHAR(8000)", DDLUtils.convertType(pg8000, DBType.POSTGRESQL), "pg不套用sqlserver上限");
	}

	/**
	 * update 2026-12-23 quickvo按源库元数据生成 @Column(type=VARCHAR, nativeType=LONGTEXT/TEXT) 的
	 * 文本LOB映射:DDL不得按VARCHAR/长度输出(目标库缺长度非法或截断长文本),也不得原样透传LONGTEXT到
	 * 非mysql库,须按目标库翻译为LOB类型(与LONGVARCHAR/CLOB分支同口径)
	 */
	@Test
	public void varcharMappedTextLobNativeTypeTranslated() {
		ColumnMeta longtext = colNative(Types.VARCHAR, "LONGTEXT");
		assertEquals("CLOB", DDLUtils.convertType(longtext, DBType.DM), "dm→CLOB");
		assertEquals("CLOB", DDLUtils.convertType(longtext, DBType.ORACLE), "oracle→CLOB");
		assertEquals("CLOB", DDLUtils.convertType(longtext, DBType.ORACLE11), "oracle11→CLOB");
		assertEquals("CLOB", DDLUtils.convertType(longtext, DBType.OCEANBASE), "ob→CLOB");
		assertEquals("LONGTEXT", DDLUtils.convertType(longtext, DBType.MYSQL), "mysql保LONGTEXT精度");
		assertEquals("LONGTEXT", DDLUtils.convertType(longtext, DBType.MYSQL57), "mysql57保LONGTEXT精度");
		assertEquals("LONGTEXT", DDLUtils.convertType(longtext, DBType.TIDB), "tidb保LONGTEXT精度");
		assertEquals("TEXT", DDLUtils.convertType(longtext, DBType.POSTGRESQL), "pg→TEXT");
		assertEquals("CLOB", DDLUtils.convertType(longtext, DBType.H2), "h2→CLOB");
		assertEquals("CLOB", DDLUtils.convertType(longtext, DBType.DB2), "db2→CLOB");
		assertEquals("NCLOB", DDLUtils.convertType(longtext, DBType.HANA), "hana→NCLOB");
		// update 2026-12-24 Doris/StarRocks文本LOB沿用CLOB/LONGVARCHAR分支的TEXT口径(真库实测:StarRocks建TEXT列
		// 映射varchar(65533)、Doris映射text,与STRING同映射,均接受TEXT DDL,与binary侧STRING/VARBINARY各自独立口径)
		assertEquals("TEXT", DDLUtils.convertType(longtext, DBType.DORIS), "doris→TEXT(真库实测可用)");
		assertEquals("TEXT", DDLUtils.convertType(longtext, DBType.STARROCKS), "starrocks→TEXT(真库实测可用)");
		// quickvo带长度(如Integer.MAX_VALUE)时不再生成VARCHAR(10485760),仍按LOB
		ColumnMeta sized = colNative(Types.VARCHAR, "LONGTEXT");
		sized.setColumnSize(Integer.MAX_VALUE);
		assertEquals("CLOB", DDLUtils.convertType(sized, DBType.ORACLE), "带长度仍翻译CLOB");
		assertEquals("LONGTEXT", DDLUtils.convertType(sized, DBType.MYSQL), "mysql带长度仍保LONGTEXT");
		// type=OTHER(未显式写type) + nativeType文本LOB:同样翻译,不原样透传LONGTEXT
		assertEquals("CLOB", DDLUtils.convertType(colNative(Types.OTHER, "LONGTEXT"), DBType.DM), "other+dogtext→CLOB");
		assertEquals("LONGTEXT", DDLUtils.convertType(colNative(Types.OTHER, "LONGTEXT"), DBType.MYSQL),
				"other+longtext mysql保LONGTEXT");
		// TEXT 口径:非mysql系翻译为CLOB/TEXT(不原样透传TEXT到不支持的库)
		assertEquals("CLOB", DDLUtils.convertType(colNative(Types.VARCHAR, "TEXT"), DBType.ORACLE), "varchar+text→CLOB");
		assertEquals("TEXT", DDLUtils.convertType(colNative(Types.VARCHAR, "TEXT"), DBType.MYSQL), "mysql保留TEXT");
		// update 2026-12-24 nativeType带括号长度修饰时仅保留基础类型名,MYSQL LONG/MEDIUM/TINY TEXT不接受(M)
		for (String nt : new String[] { "TEXT(2147483647)", "LONGTEXT(100)", "MEDIUMTEXT(100)", "TINYTEXT(100)" }) {
			assertEquals(nt.substring(0, nt.indexOf('(')), DDLUtils.convertType(colNative(Types.VARCHAR, nt), DBType.MYSQL),
					"带括号文本LOB nativeType取基础类型: " + nt);
		}
		// 普通VARCHAR/nativeType非文本LOB不受影响
		ColumnMeta plain = colNative(Types.VARCHAR, "varchar(100)");
		plain.setColumnSize(100);
		assertEquals("VARCHAR(100)", DDLUtils.convertType(plain, DBType.ORACLE));
		assertEquals("VARCHAR(100)", DDLUtils.convertType(plain, DBType.DM));
		// CLOB/LONGVARCHAR既有行为不变
		assertEquals("TEXT", DDLUtils.convertType(colNative(Types.CLOB, "longtext"), DBType.MYSQL));
		assertEquals("CLOB", DDLUtils.convertType(colNative(Types.LONGVARCHAR, "longtext"), DBType.ORACLE));
		// update 2026-12-25 LONGVARCHAR的mysql透传同口径去括号长度修饰(此前LONGTEXT(100)原样透传生成非法DDL)
		for (String nt : new String[] { "LONGTEXT(100)", "MEDIUMTEXT(100)", "TINYTEXT(100)", "TEXT(2147483647)" }) {
			String base = nt.substring(0, nt.indexOf('('));
			assertEquals(base, DDLUtils.convertType(colNative(Types.LONGVARCHAR, nt), DBType.MYSQL),
					"LONGVARCHAR带括号nativeType取基础类型(mysql): " + nt);
			assertEquals(base, DDLUtils.convertType(colNative(Types.LONGVARCHAR, nt), DBType.MYSQL57),
					"LONGVARCHAR带括号nativeType取基础类型(mysql57): " + nt);
			assertEquals(base, DDLUtils.convertType(colNative(Types.LONGVARCHAR, nt), DBType.TIDB),
					"LONGVARCHAR带括号nativeType取基础类型(tidb): " + nt);
		}
		// 无括号nativeType透传行为不变
		assertEquals("longtext", DDLUtils.convertType(colNative(Types.LONGVARCHAR, "longtext"), DBType.MYSQL));
		// update 2026-12-23 Oracle的NCLOB族须保留NCLOB(与DML to_nclob定型一致),不能统一降为CLOB
		assertEquals("NCLOB", DDLUtils.convertType(colNative(Types.VARCHAR, "NCLOB"), DBType.ORACLE), "varchar+nclob");
		assertEquals("NCLOB", DDLUtils.convertType(colNative(Types.OTHER, "NCLOB"), DBType.ORACLE11),
				"other+nclob");
		assertEquals("NCLOB", DDLUtils.convertType(col(Types.NCLOB), DBType.ORACLE), "type=NCLOB");
		assertEquals("NCLOB", DDLUtils.convertType(col(Types.LONGNVARCHAR), DBType.ORACLE), "LONGNVARCHAR");
		assertEquals("NCLOB", DDLUtils.convertType(colNative(Types.CLOB, "NCLOB"), DBType.ORACLE),
				"type=CLOB+nativeType=NCLOB");
		assertEquals("CLOB", DDLUtils.convertType(col(Types.CLOB), DBType.ORACLE), "普通CLOB保持");
		assertEquals("CLOB", DDLUtils.convertType(col(Types.NCLOB), DBType.DM), "DM未改");
	}

	/**
	 * update 2026-12-23 二进制LOB nativeType映射:mysql系保留源blob精度(避免LONGBLOB降级BLOB),
	 * 其余目标按二进制LOB翻译(避免OTHER+nativeType=longblob原样透传非法DDL)
	 */
	@Test
	public void binaryLobNativeTypeTranslated() {
		ColumnMeta blobLong = colNative(Types.BLOB, "longblob");
		assertEquals("longblob", DDLUtils.convertType(blobLong, DBType.MYSQL), "mysql保longblob精度");
		assertEquals("longblob", DDLUtils.convertType(blobLong, DBType.TIDB), "tidb保longblob精度");
		assertEquals("BLOB", DDLUtils.convertType(blobLong, DBType.ORACLE), "oracle→BLOB");
		assertEquals("BLOB", DDLUtils.convertType(blobLong, DBType.DM), "dm→BLOB");
		assertEquals("BYTEA", DDLUtils.convertType(blobLong, DBType.POSTGRESQL), "pg→BYTEA");
		assertEquals("VARBINARY(MAX)", DDLUtils.convertType(blobLong, DBType.SQLSERVER), "sqlserver→VARBINARY(MAX)");
		assertEquals("BLOB", DDLUtils.convertType(blobLong, DBType.H2), "h2→BLOB");
		assertEquals("BLOB", DDLUtils.convertType(blobLong, DBType.DB2), "db2→BLOB");
		assertEquals("BLOB", DDLUtils.convertType(blobLong, DBType.HANA), "hana→BLOB");
		ColumnMeta otherMedium = colNative(Types.OTHER, "mediumblob");
		assertEquals("mediumblob", DDLUtils.convertType(otherMedium, DBType.MYSQL), "other+mediumblob mysql透传");
		assertEquals("BLOB", DDLUtils.convertType(otherMedium, DBType.ORACLE), "other+blob→BLOB");
		assertEquals("BYTEA", DDLUtils.convertType(otherMedium, DBType.POSTGRESQL), "other+blob pg→BYTEA");
		ColumnMeta varTiny = colNative(Types.VARBINARY, "TINYBLOB");
		assertEquals("TINYBLOB", DDLUtils.convertType(varTiny, DBType.MYSQL), "var+tinyblob mysql保精");
		assertEquals("BLOB", DDLUtils.convertType(varTiny, DBType.ORACLE), "var+blob oracle→BLOB");
		assertEquals("STRING", DDLUtils.convertType(varTiny, DBType.DORIS), "doris→STRING");
		assertEquals("VARBINARY", DDLUtils.convertType(varTiny, DBType.STARROCKS), "starrocks→VARBINARY");
		// 普通二进制列/无nativeType不受影响
		ColumnMeta var = colNative(Types.VARBINARY, "varbinary(100)");
		var.setColumnSize(100);
		assertEquals("VARBINARY(100)", DDLUtils.convertType(var, DBType.MYSQL), "普通VARBINARY保持");
		assertEquals("BLOB", DDLUtils.convertType(var, DBType.ORACLE), "普通VARBINARY oracle→BLOB");
		ColumnMeta plainVar = col(Types.VARBINARY);
		plainVar.setColumnSize(50);
		assertEquals("VARBINARY(50)", DDLUtils.convertType(plainVar, DBType.MYSQL), "无nativeType保持");
		assertEquals("BLOB", DDLUtils.convertType(col(Types.BLOB), DBType.MYSQL), "无nativeType BLOB保持");
		for (String nt : new String[] { "LONGBLOB(100)", "MEDIUMBLOB(100)", "TINYBLOB(100)" }) {
			assertEquals(nt.substring(0, nt.indexOf('(')), DDLUtils.convertType(colNative(Types.VARBINARY, nt), DBType.MYSQL),
					"带括号二进制LOB nativeType取基础类型: " + nt);
		}
	}
}
