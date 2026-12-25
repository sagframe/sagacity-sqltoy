package org.sagacity.sqltoy.utils;

import java.io.IOException;
import java.io.OutputStream;
import java.io.Reader;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Array;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.NClob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.SqlExecuteStat;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.callback.CallableStatementResultHandler;
import org.sagacity.sqltoy.callback.DecryptHandler;
import org.sagacity.sqltoy.callback.InsertRowCallbackHandler;
import org.sagacity.sqltoy.callback.PreparedStatementResultHandler;
import org.sagacity.sqltoy.callback.RowCallbackHandler;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.DataType;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.FieldMeta;
import org.sagacity.sqltoy.config.model.SqlWithAnalysis;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.IgnoreCaseSet;
import org.sagacity.sqltoy.model.JdbcTypes;
import org.sagacity.sqltoy.model.SqlInjectionLevel;
import org.sagacity.sqltoy.model.TreeTableModel;
import org.sagacity.sqltoy.plugins.TypeHandler;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @author zhongxuchen
 * @version v1.3,Date:2009-04-14
 * @project sagacity-sqltoy
 * @description 数据库sql相关的处理工具
 * @modify Date:2011-08-18
 *         {移植BaseDaoSupport中分页移植到SqlUtil中，将数据库表、外键、主键等库和表信息移植到DBUtil中 }
 * @modify Date:2011-08-22 修复getJdbcRecordCount中因group分组查询导致的错误， 如select
 *         name,count(*) from table group by name}
 * @modify Date:2012-11-21
 *         {完善分页查询语句中存在union的处理机制,框架自动判断是否存在union,有union则自动实现外层包裹}
 * @modify Date:2017-06-05 剔除注释时用空白填补,防止出现类似原本:select xxx from 变成select xxxfrom
 * @modify Date:2017-06-14 修复针对阿里的druid数据库datasource针对clob类型处理的错误
 * @modify Date:2019-07-05 剔除对druid clob bug的支持(druid 1.1.10 已经修复)
 * @modify Date:2020-06-18 用BeanUtil代替BeanInfo中getWriteMethod,完成对象属性赋值
 * @modify Date:2024-07-12 优化sql注释剔除的处理,兼容sql中存在/* 但没有对应收尾--*\/符号的场景
 */
@SuppressWarnings({ "rawtypes", "unchecked" })
public class SqlUtil {
	/**
	 * 定义日志
	 */
	private final static Logger logger = LoggerFactory.getLogger(SqlUtil.class);

	/**
	 * sql中的单行注释
	 */
	public final static Pattern maskPattern = Pattern.compile("\\/\\*[^+!]");
	public static final Pattern GROUP_BY_PATTERN = Pattern.compile("(?i)\\Wgroup\\s+by\\W");
	public static final Pattern ORDER_BY_PATTERN = Pattern.compile("(?i)\\Worder\\s+by\\W");

	public static final Pattern UPCASE_ORDER_PATTERN = Pattern.compile("\\WORder\\s+");

	public static final Pattern ONE_QUOTA = Pattern.compile("\'");
	public static final Pattern DOUBLE_QUOTA = Pattern.compile("\"");

	// 判断sql是否是merge into 开头
	public static final Pattern MERGE_INTO_PATTERN = Pattern.compile("^merge\\s+into\\s+");

	// update 2026-9-14
	// validateInArg去除in参数中的空白:原每次replaceAll("\\s+","")隐式编译,改静态Pattern
	private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");

	// 只针对比较符号、和(的日期字符加函数
	public static final Pattern COMPARE_PATTERN = Pattern
			.compile("(?i)(\\<|\\=|\\>|\\<\\>|\\!\\=|\\<\\=|\\>\\=|\\Wand|\\Wbetween|\\()\\s*$");

	// update 2026-11-21 纯标量比较符结尾(=、!=、<>、>=、<=、>、<),区别于COMPARE_PATTERN
	// (后者另含and/between/(——in(、between等位置的数组参数维持逗号串形态,不参与数组字面量分派)
	public static final Pattern SCALAR_COMPARE_PATTERN = Pattern
			.compile("(\\<\\>|\\!\\=|\\<\\=|\\>\\=|=|\\>|\\<)\\s*$");

	/**
	 * 查询select 匹配
	 */
	public static final String SELECT_REGEX = "\\Wselect\\s+";

	/**
	 * 查询from 匹配
	 */
	public static final String FROM_REGEX = "\\s+from[\\(\\s+]";

	// union 匹配模式
	public static final Pattern UNION_PATTERN = Pattern.compile("(?i)\\W+union\\W+");
	// 集合运算匹配模式:union/intersect/except/minus(分页派生表包裹判定,与 UNION_PATTERN 同风格)
	// update 2026-11-12 排除函数调用形态:minus(a,b)是ClickHouse常用算术函数,关键字后紧跟"("且
	// 括号内非select时按函数处理不命中(否则CH分页误包派生表,内层重复列名报Duplicate column name);
	// except(select ...)等关键字紧贴括号的集合运算写法仍正常命中
	public static final Pattern SET_OPERATION_PATTERN = Pattern
			.compile("(?i)\\W+(union|intersect|except|minus)(?!\\s*\\((?!\\s*select))\\W+");
	public final static String BLANK = " ";
	// 为了便于sql调试(@fast不方便调试)利用/*@fast_start*/代替@fast标记位置
	private final static String[] FAST_START_REGEXS = { "(?i)\\-{2}\\s+\\@fast\\_start",
			"(?i)\\/\\*\\s*\\@fast\\_start\\s*\\*\\/" };
	private final static String[] FAST_END_REGEXS = { "(?i)\\-{2}\\s+\\@fast\\_end",
			"(?i)\\/\\*\\s*\\@fast\\_end\\s*\\*\\/" };

	// update 2026-11-24 预编译@fast标记正则:原先replaceFirst(String regex,..)每次调用各编译一次正则,
	// 改为静态Pattern数组(仍以FAST_START_REGEXS/FAST_END_REGEXS为唯一正则来源)
	private final static Pattern[] FAST_START_PATTERNS = compilePatterns(FAST_START_REGEXS);
	private final static Pattern[] FAST_END_PATTERNS = compilePatterns(FAST_END_REGEXS);

	private static Pattern[] compilePatterns(String[] regexs) {
		Pattern[] patterns = new Pattern[regexs.length];
		for (int i = 0; i < regexs.length; i++) {
			patterns[i] = Pattern.compile(regexs[i]);
		}
		return patterns;
	}

	// 数字、字母、下划线、横杠
	public static final Pattern STRICT_WORD = Pattern.compile("^[a-zA-Z0-9_\\-\\.]+$");
	// 含中文、点号、%号、单引号、双引号、@
	public static final Pattern RELAXED_WORD = Pattern
			.compile("^[a-zA-Z0-9_\\-\u4e00-\u9fa5\\.\\%'\"@\\[\\]\\（\\）\\【\\】\\{\\}]+$");

	// 函数:abc_edf( 或 abc(
	public static final Pattern FUNCTION_PATTERN = Pattern
			.compile("(?i)\\b([a-zA-Z]+)(_[a-zA-Z]+)*\\s*\\([\\w\\W]*\\)");

	// hint /*+ xxx */
	public static final Pattern COMMENT_PATTERN = Pattern.compile("(?i)\\/\\*\\s*\\+[\\w\\W]*\\*\\/");

	/**
	 * 条件表达式:or 1=1 或 and 1<>1
	 */
	public static final Pattern CONDITION_PATTERN = Pattern
			.compile("(?i)\\b((or|and)\\s+)?[\\w\\W]+(>|>=|<>|=|<|<=|!=|(between\\b)|(is\\s+))\\s*");

	// 关键词
	public static final Pattern SQL_KEYWORD_PATTERN = Pattern.compile(
			"(?i)\\b(SELECT|INSERT|UPDATE|DELETE|DROP|CREATE|ALTER|UNION|JOIN|WHERE|FROM|DISTINCT|EXECUTE|EXEC|HAVING|(TRUNCATE\\s+TABLE)|(ORDER\\s+BY)|(GROUP\\s+BY)|(MERGE\\s+INTO)|(LIMIT\\s+\\d+)|(OFFSET\\s+\\d+))\\b");

	// sql 注入关键字默认表(不可变引用);运行态见 sqlInjectionKeyWords。字段不再公开,杜绝的是
	// "直接赋值换引用"与"改数组槽位"这两条削弱校验的路径;运行期整体替换仍可经下方公开 setter
	private static final Pattern[] DEFAULT_SQL_INJECTION_KEY_WORDS = { FUNCTION_PATTERN, COMMENT_PATTERN,
			CONDITION_PATTERN, SQL_KEYWORD_PATTERN };

	private static volatile Pattern[] sqlInjectionKeyWords = Arrays.copyOf(DEFAULT_SQL_INJECTION_KEY_WORDS,
			DEFAULT_SQL_INJECTION_KEY_WORDS.length);

	/**
	 * 读取当前注入关键字 Pattern 表(返回拷贝,外部改槽位不影响内部)
	 */
	public static Pattern[] getSqlInjectionKeyWords() {
		Pattern[] current = sqlInjectionKeyWords;
		return Arrays.copyOf(current, current.length);
	}

	/**
	 * 替换注入关键字 Pattern 表(防御拷贝写入,拒绝 null/空表/含 null 槽位)。
	 * SqlToyContext 的 sqlInjectionRegexes 首占路径经此写入;本方法本身是公开扩展点,
	 * 直接调用会绕过 SqlToyContext 的"首个 context 生效"守卫,应用侧定制请优先走 sqlInjectionRegexes 配置
	 */
	public static void setSqlInjectionKeyWords(Pattern[] patterns) {
		if (patterns == null || patterns.length == 0) {
			throw new IllegalArgumentException("sqlInjectionKeyWords patterns must not be null or empty!");
		}
		for (int i = 0; i < patterns.length; i++) {
			if (patterns[i] == null) {
				throw new IllegalArgumentException("sqlInjectionKeyWords patterns[" + i + "] must not be null!");
			}
		}
		sqlInjectionKeyWords = Arrays.copyOf(patterns, patterns.length);
	}

	/**
	 * 恢复内置默认注入关键字表;供测试 tearDown 清理,产品路径勿调用。
	 * 与 setter 一样是公开方法,直接调用同样绕过 SqlToyContext 的首占守卫
	 */
	public static void restoreDefaultSqlInjectionKeyWords() {
		sqlInjectionKeyWords = Arrays.copyOf(DEFAULT_SQL_INJECTION_KEY_WORDS,
				DEFAULT_SQL_INJECTION_KEY_WORDS.length);
	}

	// pg 类型转化表达式
	private static final Pattern PG_CAST_PATTERN = Pattern
			.compile("::[a-zA-Z_][a-zA-Z0-9_]*(?:\\s+[a-zA-Z0-9_]+)?(?:\\(\\d+(?:,\\d+)?\\))?$");

	/**
	 * 存放转换后的sql
	 */
	private static ConcurrentHashMap<String, String> convertSqlMap = new ConcurrentHashMap<String, String>();

	// convertSqlMap的key含updateByQuery等动态sql,必须有容量上限防止无界内存增长
	private static final int CONVERT_SQL_CACHE_MAX_SIZE = 2000;

	// update 2026-9-13 sql 注释过滤器(ConcurrentHashMap,与convertSqlMap同并发策略)
	private static final ConcurrentHashMap<String, String> sqlCommentfilters = new ConcurrentHashMap<>();

	static {
		// 排除表字段说明（注释）中的";"符号
		sqlCommentfilters.put("'", "'");
		sqlCommentfilters.put("(", ")");
		sqlCommentfilters.put("{", "}");
	}

	// update 2026-9-13 mssql-jdbc
	// Geometry反射句柄缓存(同ResultUtils.MSSQL_GEO_*模式):驱动不在classpath时句柄为null整体回退,避免rs逐行回写时重复Class.forName/getMethod
	private static final java.lang.reflect.Method MSSQL_GEOMETRY_PARSE;
	private static final java.lang.reflect.Method MSSQL_GEOMETRY_SERIALIZE;

	static {
		java.lang.reflect.Method parse = null;
		java.lang.reflect.Method serialize = null;
		try {
			Class<?> geoCls = Class.forName("com.microsoft.sqlserver.jdbc.Geometry");
			parse = geoCls.getMethod("parse", String.class);
			serialize = geoCls.getMethod("serialize");
		} catch (Throwable ignore) {
			// mssql-jdbc不在classpath时geometry回退字符串绑定
		}
		MSSQL_GEOMETRY_PARSE = parse;
		MSSQL_GEOMETRY_SERIALIZE = serialize;
	}

	// update 2026-9-13 microsoft.sql.Vector反射句柄缓存(12.x驱动无此类时为null回退)
	private static final java.lang.reflect.Constructor<?> MSSQL_VECTOR_CONSTRUCTOR;
	private static final Object MSSQL_VECTOR_FLOAT32;

	static {
		java.lang.reflect.Constructor<?> constructor = null;
		Object float32 = null;
		try {
			Class<?> vecCls = Class.forName("microsoft.sql.Vector");
			Class<?> dimTypeCls = Class.forName("microsoft.sql.Vector$VectorDimensionType");
			float32 = Enum.valueOf((Class<? extends Enum>) dimTypeCls, "FLOAT32");
			constructor = vecCls.getConstructor(int.class, dimTypeCls, Object[].class);
		} catch (Throwable ignore) {
			// 驱动不支持vector时回退
		}
		MSSQL_VECTOR_CONSTRUCTOR = constructor;
		MSSQL_VECTOR_FLOAT32 = float32;
	}

	private SqlUtil() {
	}

	/**
	 * 合成数据库in 查询的条件(不建议使用)
	 * 
	 * @param conditions :数据库in条件的数据集合，可以是POJO List或Object[]
	 * @param colIndex   :二维数组对应列编号
	 * @param property   :POJO property
	 * @param isChar     :in 是否要加单引号
	 * @return:example:1,2,3或'1','2','3'
	 */
	public static String combineQueryInStr(Object conditions, Integer colIndex, String property, boolean isChar) {
		StringBuilder conditons = new StringBuilder(64);
		String flag = "";
		// 是否是字符类型
		if (isChar) {
			flag = "'";
		}
		// 判断数据集合维度
		int dimen = CollectionUtil.judgeObjectDimen(conditions);
		switch (dimen) {
		// 单个数据
		case 0: {
			conditons.append(flag).append(conditions.toString()).append(flag);
			break;
		}
		// 一维数组
		case 1: {
			Object[] array;
			if (conditions instanceof Collection) {
				array = ((Collection) conditions).toArray();
			} else if (conditions.getClass().isArray()) {
				array = CollectionUtil.convertArray(conditions);
			} else {
				array = ((Map) conditions).values().toArray();
			}
			for (int i = 0; i < array.length; i++) {
				if (i != 0) {
					conditons.append(",");
				}
				conditons.append(flag);
				if (null == property) {
					conditons.append(array[i]);
				} else {
					conditons.append(BeanUtil.getProperty(array[i], property));
				}
				conditons.append(flag);
			}
			break;
		}
		// 二维数据
		case 2: {
			Object[][] array;
			if (conditions instanceof Collection) {
				array = CollectionUtil.twoDimenlistToArray((Collection) conditions);
			} else if (conditions instanceof Object[][]) {
				array = (Object[][]) conditions;
			} else {
				array = CollectionUtil.twoDimenlistToArray(((Map) conditions).values());
			}
			for (int i = 0; i < array.length; i++) {
				if (i != 0) {
					conditons.append(",");
				}
				conditons.append(flag);
				if (null == property) {
					conditons.append(array[i][colIndex.intValue()]);
				} else {
					conditons.append(BeanUtil.getProperty(array[i][colIndex.intValue()], property));
				}
				conditons.append(flag);
			}
			break;
		}
		}
		return conditons.toString();
	}

	/**
	 * 自动进行类型转换, 设置sql中的参数条件的值
	 * 
	 * @param typeHandler 自定义类型处理器，非null时优先通过其完成参数设置
	 * @param conn        数据库连接对象
	 * @param profile     数据库类型，参见DataSourceUtils.DBType
	 * @param pst         PreparedStatement预编译语句对象
	 * @param params      参数值数组
	 * @param paramsType  参数对应的java.sql.Types类型数组，null时按参数值自动判断类型
	 * @param fromIndex   参数起始下标偏移，存储过程调用从1开始时传1，一般为0
	 * @throws SQLException
	 * @throws IOException
	 */
	public static void setParamsValue(TypeHandler typeHandler, Connection conn, final DBProfile profile,
			PreparedStatement pst, Object[] params, Integer[] paramsType, int fromIndex)
			throws SQLException, IOException {
		// fromIndex 针对存储过程调用存在从1开始,如:{?=call xxStore()}
		// 一般情况fromIndex 都是0
		if (null != params && params.length > 0) {
			int n = params.length;
			int startIndex = fromIndex + 1;
			if (null == paramsType || paramsType.length == 0) {
				// paramsType=-1 表示按照参数值来判断类型
				for (int i = 0; i < n; i++) {
					setParamValue(typeHandler, conn, profile, pst, params[i], JdbcTypes.OTHER, startIndex + i);
				}
			} else {
				int typeLen = paramsType.length - 1;
				for (int i = 0; i < n; i++) {
					setParamValue(typeHandler, conn, profile, pst, params[i],
							(i > typeLen) ? JdbcTypes.OTHER : paramsType[i], startIndex + i);
				}
			}
		}
	}

	/**
	 * 设置sql中的参数条件的值
	 * 
	 * @param typeHandler 自定义类型处理器，非null时优先通过其完成参数设置
	 * @param conn        数据库连接对象(clob、blob等类型创建需要)
	 * @param dbProfile   数据库类型，参见DataSourceUtils.DBType
	 * @param pst         PreparedStatement预编译语句对象
	 * @param paramValue  参数值，null时按jdbcType设置null
	 * @param jdbcType    java.sql.Types定义的JDBC类型，-1表示按参数值自动判断
	 * @param paramIndex  参数位置下标(从1开始)
	 * @throws SQLException
	 * @throws IOException
	 */
	public static void setParamValue(TypeHandler typeHandler, Connection conn, final DBProfile dbProfile,
			PreparedStatement pst, Object paramValue, int jdbcType, int paramIndex) throws SQLException, IOException {
		int dbType = dbProfile.getDbType();
		// jdbc部分数据库赋null值时必须要指定数据类型
		if (null == paramValue) {
			setNullParam(typeHandler, dbProfile, dbType, pst, jdbcType, paramIndex);
			return;
		}
		// 自定义类型处理器，完成setValue处理
		if (typeHandler != null && typeHandler.setValue(dbType, pst, paramIndex, jdbcType, paramValue)) {
			return;
		}
		if (jdbcType == JdbcTypes.JSON || jdbcType == JdbcTypes.JSONB) {
			JSONTypeUtil.setJSONValue(dbProfile, dbType, pst, paramIndex, jdbcType, paramValue);
			return;
		}
		// vector向量类型,pgvector、oracle 23ai、mysql heatwave等均接受'[1,2,3]'字符串形式
		if (jdbcType == JdbcTypes.VECTOR) {
			setVectorValue(dbProfile, pst, paramIndex, paramValue);
			return;
		}
		// update 2026-11-22 uuid类型参数赋值:String/java.util.UUID承载
		if (jdbcType == JdbcTypes.UUID) {
			// pg内核系/h2: setObject(java.util.UUID)按JDBC原生uuid类型映射(此前setObject(str,OTHER)
			// 在pgjdbc仍按varchar发送,直插uuid列报character varying不匹配,真库实证);
			// 其余目标uuid以varchar(36)族标量列承载(DDL族映射),setString即正确
			String uuidStr = paramValue.toString();
			if (dbType == DBType.POSTGRESQL || dbType == DBType.POSTGRESQL14 || dbType == DBType.GAUSSDB
					|| dbType == DBType.OPENGAUSS || dbType == DBType.MOGDB || dbType == DBType.STARDB
					|| dbType == DBType.OSCAR || dbType == DBType.VASTBASE || dbType == DBType.KINGBASE
					|| dbType == DBType.HIGHGO || dbType == DBType.H2) {
				pst.setObject(paramIndex, toUuidValue(paramValue));
			} else if (dbType == DBType.SQLSERVER) {
				// update 2026-11-22 UNIQUEIDENTIFIER为原生GUID(非varchar承载),须36位规范形:32位无连字符
				// (框架生成形态)直setString报"Conversion failed...to uniqueidentifier"(真库实证),规范化后绑定
				pst.setString(paramIndex, toUuidValue(paramValue).toString());
			} else {
				pst.setString(paramIndex, uuidStr);
			}
			return;
		}
		// geometry空间类型,统一以WKT字符串为媒介
		if (jdbcType == JdbcTypes.GEOMETRY) {
			setGeometryValue(dbProfile, pst, paramIndex, paramValue);
			return;
		}
		// update 2026-9-14 按参数值类型分派到类型组处理方法:组间调用序与组内instanceof
		// 链序逐一保持原链原序。顺序敏感警告:util.Date家族须维持sql.Timestamp在
		// util.Date之前、sql.Date/sql.Time在util.Date之后的现状(后两者为既有死分支,
		// 重排会激活它们并改变非CLICKHOUSE库上sql.Date/sql.Time参数的绑定行为)
		if (setTextParam(conn, dbProfile, dbType, pst, jdbcType, paramIndex, paramValue)) {
			return;
		}
		if (setNumberParam(dbProfile, pst, jdbcType, paramIndex, paramValue)) {
			return;
		}
		if (setDateTimeParam(dbProfile, dbType, pst, jdbcType, paramIndex, paramValue)) {
			return;
		}
		setBinaryAndOtherParam(conn, dbProfile, dbType, pst, jdbcType, paramIndex, paramValue);
	}

	/**
	 * update 2026-9-14 null值参数赋值:jdbc部分数据库赋null值时必须要指定数据类型
	 * (BLOB/CLOB/NCLOB/JSON/VECTOR/GEOMETRY按数据库分派setNull形态)
	 */
	private static void setNullParam(TypeHandler typeHandler, DBProfile profile, final Integer dbType,
			PreparedStatement pst, int jdbcType, int paramIndex) throws SQLException {
		if (jdbcType != java.sql.Types.NULL) {
			if (typeHandler != null && typeHandler.setNull(dbType, pst, paramIndex, jdbcType)) {
				return;
			}
			// postgresql bytea类型需要统一处理成BINARY
			if (jdbcType == java.sql.Types.BLOB) {
				if (dbType == DBType.POSTGRESQL || dbType == DBType.POSTGRESQL14) {
					pst.setNull(paramIndex, java.sql.Types.BINARY);
				} else {
					pst.setNull(paramIndex, jdbcType);
				}
			} else if (jdbcType == java.sql.Types.CLOB) {
				if (DBType.ORACLE == dbType || DBType.DB2 == dbType || DBType.OCEANBASE == dbType
						|| DBType.ORACLE11 == dbType || DBType.DM == dbType) {
					pst.setNull(paramIndex, jdbcType);
				} else {
					pst.setNull(paramIndex, java.sql.Types.VARCHAR);
				}
			} else if (jdbcType == java.sql.Types.NCLOB) {
				if (DBType.ORACLE == dbType || DBType.DB2 == dbType || DBType.OCEANBASE == dbType
						|| DBType.ORACLE11 == dbType || DBType.DM == dbType) {
					pst.setNull(paramIndex, jdbcType);
				} else {
					pst.setNull(paramIndex, java.sql.Types.NVARCHAR);
				}
			} else if (jdbcType == JdbcTypes.JSON || jdbcType == JdbcTypes.JSONB) {
				JSONTypeUtil.setNull(dbType, pst, paramIndex, jdbcType);
			} else if (jdbcType == JdbcTypes.VECTOR) {
				// vector属于数据库扩展类型,sqlserver用NVARCHAR、mysql系用VARCHAR设置null,其余按OTHER
				if (dbType == DBType.ORACLE || dbType == DBType.ORACLE11) {
					// update 2026-9-8 实测oracle 23ai的vector列null绑定:二参OTHER报ORA-17004,
					// setNull(VARCHAR)/setString(null)/setNull(2016)均可行,取VARCHAR形态
					pst.setNull(paramIndex, java.sql.Types.VARCHAR);
				} else if (dbType == DBType.SQLSERVER) {
					pst.setNull(paramIndex, java.sql.Types.NVARCHAR);
				} else if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.OCEANBASE
						|| dbType == DBType.TIDB || dbType == DBType.DORIS || dbType == DBType.STARROCKS) {
					pst.setNull(paramIndex, java.sql.Types.VARCHAR);
				} else {
					pst.setNull(paramIndex, java.sql.Types.OTHER);
				}
			} else if (jdbcType == JdbcTypes.GEOMETRY) {
				// geometry空间类型null值设置:oracle的SDO_GEOMETRY为UDT,须三参setNull带类型名
				// (实测二参OTHER/STRUCT/NULL分别报ORA-17004/ORA-17068/ORA-00932),其余策略与vector一致
				if (dbType == DBType.ORACLE || dbType == DBType.ORACLE11) {
					OracleSdoUtil.setNull(pst, paramIndex);
				} else if (dbType == DBType.SQLSERVER) {
					pst.setNull(paramIndex, java.sql.Types.NVARCHAR);
				} else if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.OCEANBASE
						|| dbType == DBType.TIDB || dbType == DBType.DORIS || dbType == DBType.STARROCKS
						|| dbType == DBType.DB2) {
					// mysql系与db2(db2gse的ST_GeomFromText参数为VARCHAR)均按VARCHAR置null
					pst.setNull(paramIndex, java.sql.Types.VARCHAR);
				} else {
					pst.setNull(paramIndex, java.sql.Types.OTHER);
				}
			} else if (jdbcType == JdbcTypes.UUID) {
				// update 2026-11-22 uuid null绑定:pg内核系/h2原生uuid列按OTHER置null;其余目标uuid为
				// varchar(36)/char(36)/uniqueidentifier承载列按VARCHAR置null——此前无UUID分支落else的
				// setNull(idx,3003),pg报"不支持的值类型"、mssql报"JDBC类型3003无效"(真库实证)
				if (NativeTypeUtils.isPgKernel(dbType) || dbType == DBType.H2) {
					pst.setNull(paramIndex, java.sql.Types.OTHER);
				} else {
					pst.setNull(paramIndex, java.sql.Types.VARCHAR);
				}
			} else if (jdbcType == java.sql.Types.OTHER && (dbType == DBType.ORACLE || dbType == DBType.ORACLE11)) {
				// update 2026-11-22 oracle拒setNull(OTHER=1111)报ORA-17004(数组族等未定型字段的null绑定,
				// 真库A/B实证VARCHAR/JSON/NULL均可);以VARCHAR置null通用可行(JSON/CLOB承载列均OK)
				pst.setNull(paramIndex, java.sql.Types.VARCHAR);
			} else if (jdbcType == java.sql.Types.BOOLEAN && dbType == DBType.VASTBASE) {
				// update 2026-11-22 vastbase boolean null:setNull(BOOLEAN)经驱动发smallint拒收、
				// setNull(VARCHAR)在无cast的insert/谓词路径报"column boolean but expression character
				// varying"
				// (真库矩阵);setNull(OTHER)为unknown,insert null与where谓词均可行,与setObject(OTHER)绑定同口径
				pst.setNull(paramIndex, java.sql.Types.OTHER);
			} else {
				pst.setNull(paramIndex, jdbcType);
			}
		} else {
			pst.setNull(paramIndex, java.sql.Types.NULL);
		}
	}

	/**
	 * update 2026-9-14 字符串与字符类型参数赋值(String/sql.Clob/Character)
	 */
	private static boolean setTextParam(Connection conn, DBProfile profile, final Integer dbType, PreparedStatement pst,
			int jdbcType, int paramIndex, Object paramValue) throws SQLException {
		String tmpStr;
		if (paramValue instanceof java.lang.String) {
			tmpStr = (String) paramValue;
			// clob 类型只有oracle、db2、dm、oceanBase等数据库支持
			if (jdbcType == java.sql.Types.CLOB) {
				if (DBType.ORACLE == dbType || DBType.DB2 == dbType || DBType.OCEANBASE == dbType
						|| DBType.ORACLE11 == dbType || DBType.DM == dbType || DBType.KINGBASE == dbType) {
					Clob clob = conn.createClob();
					clob.setString(1, tmpStr);
					pst.setClob(paramIndex, clob);
				} else {
					pst.setString(paramIndex, tmpStr);
				}
			} else if (jdbcType == java.sql.Types.NCLOB) {
				if (DBType.ORACLE == dbType || DBType.DB2 == dbType || DBType.OCEANBASE == dbType
						|| DBType.ORACLE11 == dbType || DBType.DM == dbType || DBType.KINGBASE == dbType) {
					NClob nclob = conn.createNClob();
					nclob.setString(1, tmpStr);
					pst.setNClob(paramIndex, nclob);
				} else {
					pst.setString(paramIndex, tmpStr);
				}
			} else if (jdbcType == java.sql.Types.BIGINT || jdbcType == java.sql.Types.DECIMAL
					|| jdbcType == java.sql.Types.FLOAT) {
				pst.setBigDecimal(paramIndex, new BigDecimal(tmpStr));
			} else if (jdbcType == java.sql.Types.INTEGER) {
				pst.setInt(paramIndex, Integer.valueOf(tmpStr));
			} else if (jdbcType == java.sql.Types.DATE) {
				// update 2026-12-24 JDBC墙钟口径:文本按框架时区解析后统一用DateUtil转墙钟java.sql值
				pst.setDate(paramIndex, DateUtil.getSqlDate(parseTextDateParam(tmpStr, jdbcType)));
			} else if (jdbcType == java.sql.Types.TIMESTAMP) {
				pst.setTimestamp(paramIndex, DateUtil.getTimestamp(parseTextDateParam(tmpStr, jdbcType)));
			} else if (jdbcType == java.sql.Types.TIME) {
				pst.setTime(paramIndex,
						DateUtil.asTime(DateUtil.asLocalTime(parseTextDateParam(tmpStr, jdbcType))));
			} else {
				if (jdbcType == java.sql.Types.BOOLEAN) {
					if (tmpStr.equalsIgnoreCase("true") || tmpStr.equals("1")) {
						pst.setBoolean(paramIndex, true);
					} else {
						pst.setBoolean(paramIndex, false);
					}
				} else {
					pst.setString(paramIndex, tmpStr);
				}
			}
			return true;
		}
		// clob实参(以String形态绑定)
		if (paramValue instanceof java.sql.Clob) {
			tmpStr = clobToString((java.sql.Clob) paramValue);
			pst.setString(paramIndex, tmpStr);
			return true;
		}
		if (paramValue instanceof java.lang.Character) {
			tmpStr = ((Character) paramValue).toString();
			pst.setString(paramIndex, tmpStr);
			return true;
		}
		return false;
	}

	/**
	 * update 2026-11-13 DATE/TIME/TIMESTAMP字符串绑定前的判空:
	 * DateUtil.parseString解析失败返回null,原实现直接new Date(null.getTime())抛NPE,
	 * 真实原因(值不可解析)被掩盖;改为抛可读IllegalArgumentException。
	 * 本方法只做判空,不改变DateUtil的宽松解析/滚动语义(strict校验单独评估)。
	 *
	 * @param value    待绑定字符串
	 * @param jdbcType java.sql.Types.DATE/TIME/TIMESTAMP
	 * @return 解析后的日期对象,不会为null
	 */
	private static java.util.Date parseTextDateParam(String value, int jdbcType) {
		java.util.Date date = DateUtil.parseString(value);
		if (date == null) {
			throw new IllegalArgumentException(
					"the parameter value [" + value + "] can not be parsed as jdbcType [" + jdbcType + "]!");
		}
		return date;
	}

	/**
	 * update 2026-9-14
	 * 数值类型参数赋值(Integer/BigDecimal/BigInteger/Double/Long/Float/Short/Byte)
	 */
	private static boolean setNumberParam(DBProfile profile, PreparedStatement pst, int jdbcType, int paramIndex,
			Object paramValue) throws SQLException {
		if (paramValue instanceof java.lang.Integer) {
			// update 2023-6-2 兼容前端int对应数据库是boolean场景
			Integer paramInt = (Integer) paramValue;
			if (jdbcType == java.sql.Types.BOOLEAN) {
				if (paramInt == 1) {
					pst.setBoolean(paramIndex, true);
				} else {
					pst.setBoolean(paramIndex, false);
				}
			} else if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, paramValue.toString());
			} else {
				pst.setInt(paramIndex, paramInt);
			}
			return true;
		}
		if (paramValue instanceof java.math.BigDecimal) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, ((BigDecimal) paramValue).toPlainString());
			} else {
				pst.setBigDecimal(paramIndex, (BigDecimal) paramValue);
			}
			return true;
		}
		if (paramValue instanceof java.math.BigInteger) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, paramValue.toString());
			} else {
				pst.setBigDecimal(paramIndex, new BigDecimal(((BigInteger) paramValue)));
			}
			return true;
		}
		if (paramValue instanceof java.lang.Double) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, paramValue.toString());
			} else {
				pst.setDouble(paramIndex, ((Double) paramValue));
			}
			return true;
		}
		if (paramValue instanceof java.lang.Long) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, paramValue.toString());
			} else {
				pst.setLong(paramIndex, ((Long) paramValue));
			}
			return true;
		}
		if (paramValue instanceof java.lang.Float) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, paramValue.toString());
			} else {
				pst.setFloat(paramIndex, ((Float) paramValue));
			}
			return true;
		}
		if (paramValue instanceof java.lang.Short) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, paramValue.toString());
			} else {
				pst.setShort(paramIndex, (java.lang.Short) paramValue);
			}
			return true;
		}
		if (paramValue instanceof java.lang.Byte) {
			pst.setByte(paramIndex, (Byte) paramValue);
			return true;
		}
		return false;
	}

	/**
	 * update 2026-9-14 日期时间类型参数赋值(LocalDateTime/OffsetDateTime/ZonedDateTime/
	 * LocalDate/sql.Timestamp/util.Date/sql.Date/LocalTime/sql.Time)。
	 * 顺序敏感:sql.Timestamp必须在util.Date之前(子类),sql.Date与sql.Time分支位于
	 * util.Date之后为既有现状(实际不可达的死分支),勿调整
	 */
	private static boolean setDateTimeParam(DBProfile profile, final Integer dbType, PreparedStatement pst,
			int jdbcType, int paramIndex, Object paramValue) throws SQLException {
		if (paramValue instanceof java.time.LocalDateTime) {
			// 带时区的日期类型
			if (jdbcType == java.sql.Types.TIMESTAMP_WITH_TIMEZONE) {
				pst.setObject(paramIndex,
						((LocalDateTime) paramValue).atZone(SqlToyConstants.getZoneId()).toOffsetDateTime());
			} else if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, ((LocalDateTime) paramValue).format(DateTimeFormatter.ISO_DATE_TIME));
			} else {
				pst.setTimestamp(paramIndex, Timestamp.valueOf((LocalDateTime) paramValue));
			}
			return true;
		}
		if (paramValue instanceof OffsetDateTime) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, ((OffsetDateTime) paramValue).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
			} else if (dbType == DBType.DB2) {
				// update 2026-11-22 db2无TIMESTAMP WITH TIME
				// ZONE(DDL承载TIMESTAMP),驱动拒OffsetDateTime
				// (-4461,真库A/B实证);按DateUtil约定toLocalDateTime保墙钟时间,setObject(LocalDateTime)可行
				pst.setObject(paramIndex, ((OffsetDateTime) paramValue).toLocalDateTime());
			} else {
				pst.setObject(paramIndex, (OffsetDateTime) paramValue);
			}
			return true;
		}
		if (paramValue instanceof ZonedDateTime) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, (((ZonedDateTime) paramValue).toOffsetDateTime())
						.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
			} else if (dbType == DBType.DB2) {
				// 同OffsetDateTime:db2驱动拒带时区对象,toLocalDateTime保墙钟时间(真库实证)
				pst.setObject(paramIndex, ((ZonedDateTime) paramValue).toLocalDateTime());
			} else {
				pst.setObject(paramIndex, ((ZonedDateTime) paramValue).toOffsetDateTime());
			}
			return true;
		}
		if (paramValue instanceof java.time.LocalDate) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, ((LocalDate) paramValue).format(DateTimeFormatter.ISO_LOCAL_DATE));
			} else {
				pst.setDate(paramIndex, java.sql.Date.valueOf((LocalDate) paramValue));
			}
			return true;
		}
		if (paramValue instanceof java.sql.Timestamp) {
			// 带时区的日期类型
			if (jdbcType == java.sql.Types.TIMESTAMP_WITH_TIMEZONE) {
				// 带时区列按瞬时保留(不受墙钟口径影响)
				pst.setObject(paramIndex, ((Date) paramValue).toInstant().atZone(SqlToyConstants.getZoneId())
						.toOffsetDateTime());
			} else if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, DateUtil.formatDate(paramValue, DateUtil.FORMAT.DATETIME_HORIZONTAL));
			} else {
				pst.setTimestamp(paramIndex, (java.sql.Timestamp) paramValue);
			}
			return true;
		}
		if (paramValue instanceof java.util.Date) {
			// 带时区的日期类型
			if (jdbcType == java.sql.Types.TIMESTAMP_WITH_TIMEZONE) {
				// update 2026-12-25 sql.Date/sql.Time重写toInstant抛UnsupportedOperationException且仅承载墙钟字段,
				// 按框架时区取LocalDateTime墙钟后再带偏移;util.Date/Timestamp按瞬时保留(不受墙钟口径影响)
				if (paramValue instanceof java.sql.Date || paramValue instanceof java.sql.Time) {
					pst.setObject(paramIndex, DateUtil.asLocalDateTime((Date) paramValue)
							.atZone(SqlToyConstants.getZoneId()).toOffsetDateTime());
				} else {
					pst.setObject(paramIndex, ((Date) paramValue).toInstant().atZone(SqlToyConstants.getZoneId())
							.toOffsetDateTime());
				}
			} else if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, DateUtil.formatDate(paramValue, DateUtil.FORMAT.DATETIME_HORIZONTAL));
			} else {
				// update 2026-12-24 JDBC墙钟口径:按框架时区转Local*后用JVM默认时区编码为java.sql值
				if (dbType == DBType.CLICKHOUSE) {
					pst.setDate(paramIndex, DateUtil.getSqlDate((Date) paramValue));
				} else {
					pst.setTimestamp(paramIndex, DateUtil.getTimestamp((Date) paramValue));
				}
			}
			return true;
		}
		// 顺序敏感警告(见方法注释):sql.Date/sql.Time为util.Date之后的既有死分支,勿前移
		if (paramValue instanceof java.sql.Date) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, DateUtil.formatDate(paramValue, DateUtil.FORMAT.DATETIME_HORIZONTAL));
			} else {
				pst.setDate(paramIndex, (java.sql.Date) paramValue);
			}
			return true;
		}
		if (paramValue instanceof java.time.LocalTime) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, ((LocalTime) paramValue).format(DateTimeFormatter.ISO_LOCAL_TIME));
			} else {
				pst.setTime(paramIndex, java.sql.Time.valueOf((LocalTime) paramValue));
			}
			return true;
		}
		if (paramValue instanceof java.sql.Time) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, DateUtil.formatDate(paramValue, "HH:mm:ss"));
			} else {
				pst.setTime(paramIndex, (java.sql.Time) paramValue);
			}
			return true;
		}
		return false;
	}

	/**
	 * update 2026-9-14 二进制与其余类型参数赋值
	 * (byte[]/sql.Blob/Boolean/Object[]/Enum/Collection及未识别类型的setObject兜底)
	 */
	private static void setBinaryAndOtherParam(Connection conn, DBProfile profile, final Integer dbType,
			PreparedStatement pst, int jdbcType, int paramIndex, Object paramValue) throws SQLException, IOException {
		if (paramValue instanceof byte[]) {
			if (jdbcType == java.sql.Types.BLOB) {
				// update 2026-9-6
				// 实测PG系:pgjdbc的createBlob抛SQLFeatureNotSupportedException(SQLSTATE 0A000),
				// Hikari等连接池按SQLSTATE黑名单将连接标记为broken并关闭物理连接,导致"catch后setBytes兜底"
				// 在已死连接上执行报"This connection has been closed.";openGauss系驱动的setBlob亦发送
				// 大对象oid与bytea列不匹配。PG系bytea列原生接受setBytes,直接绑定不走createBlob/setBlob
				// (gaussdb:真GaussDB Kernel JDBC驱动连openGauss实测同样bytea类型不匹配,2026-9-6补入)
				// update 2026-11-22 统一isPgKernel覆盖10库(补HIGHGO/KINGBASE/OSCAR):与DDL
				// BLOB→BYTEA映射一致;
				// HIGHGO经pgjdbc连接,createBlob未实现致连接broken(真库实证),须直接setBytes绑定bytea
				// update 2026-11-22 doris/starrocks
				// BLOB承载VARBINARY,byte[]须setBytes二进制绑定:createBlob/setBlob
				// 经mysql协议驱动发hex字符串('010203'→DECIMAL),merge coalesce无法cast到VARBINARY(真库实证)
				if (NativeTypeUtils.isPgKernel(dbType) || dbType == DBType.DORIS || dbType == DBType.STARROCKS) {
					pst.setBytes(paramIndex, (byte[]) paramValue);
				} else {
					Blob blob = null;
					try {
						blob = conn.createBlob();
						// 流必须在finally/资源关闭语义下释放,避免write/flush异常时泄漏
						try (OutputStream out = blob.setBinaryStream(1)) {
							out.write((byte[]) paramValue);
							out.flush();
						}
						pst.setBlob(paramIndex, blob);
						// 已成功绑定给PreparedStatement,由驱动负责释放,不能在本地free
						blob = null;
					} catch (Exception e) {
						if (blob != null) {
							try {
								blob.free();
							} catch (Exception freeEx) {
								logger.warn("failed to free blob after binary stream binding failure: {}",
										freeEx.getMessage());
							}
						}
						pst.setBytes(paramIndex, (byte[]) paramValue);
					}
				}
			} else {
				pst.setBytes(paramIndex, (byte[]) paramValue);
			}
			return;
		}
		if (paramValue instanceof java.sql.Blob) {
			Blob blob = (java.sql.Blob) paramValue;
			int size = (int) blob.length();
			if (size > 0) {
				pst.setBytes(paramIndex, blob.getBytes(1, size));
			} else {
				pst.setBytes(paramIndex, new byte[0]);
			}
			return;
		}
		if (paramValue instanceof java.lang.Boolean) {
			// update 2023-10-16 增强特殊情况下的兼容
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.CHAR) {
				pst.setString(paramIndex, ((Boolean) paramValue) ? "1" : "0");
			} else if (jdbcType == java.sql.Types.INTEGER || jdbcType == java.sql.Types.SMALLINT
					|| jdbcType == java.sql.Types.TINYINT) {
				pst.setInt(paramIndex, ((Boolean) paramValue) ? 1 : 0);
			} else if (dbType == DBType.VASTBASE) {
				// update 2026-11-22 vastbase驱动setBoolean发smallint:boolean列insert/update拒收
				// (column "x" is of type boolean but expression is of type
				// smallint),cast(smallint as boolean)亦非法;
				// 以Types.OTHER的unknown文本绑定,四种上下文全通(真库矩阵:setBoolean谓词可用但insert失败、
				// setString谓词报invalid input syntax for type
				// numeric、唯setObject("true",OTHER)同时满足
				// insert/update/merge与where flag=?、flag<>?谓词)——unknown由服务器按列型推断为boolean
				pst.setObject(paramIndex, ((Boolean) paramValue) ? "true" : "false", java.sql.Types.OTHER);
			} else {
				pst.setBoolean(paramIndex, (Boolean) paramValue);
			}
			return;
		}
		// update 2023-08-02 增加默认的枚举类型处理
		if (paramValue instanceof Enum) {
			if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NCHAR
					|| jdbcType == java.sql.Types.NVARCHAR) {
				pst.setString(paramIndex, BeanUtil.getEnumValue(paramValue).toString());
			} else {
				pst.setObject(paramIndex, BeanUtil.getEnumValue(paramValue));
			}
			return;
		}
		// update 2023-5-26 增加集合类型场景支持(对应数据库Array)
		// update 2026-11-21 Object[]数组参数与Collection同路径分派:按元素具体类型转数组后经
		// setArray绑定。此前Object[]直落setObject兜底,pg系驱动(pgjdbc/openGauss分支)将数组
		// toString成"[Ljava.lang.String;@.."字符串发送,数组列insert/update/比较均报
		// malformed array literal/missing dimension value;mysql等驱动setObject对数组
		// 本就按序列化bytes处理,setObject(x,Types.ARRAY)行为一致,路径合并无回归
		// update 2026-11-21 定型数组(String[]等)直接取组件类型:空数组/全null元素亦可定型,
		// 此前按首个非null元素推断,new String[]{null}和new String[0]被静默置成SQL NULL
		// ({NULL}≠NULL、{}≠NULL,pg数组语义下均为有效值);仅Object[](组件为Object)和
		// Collection(泛型擦除)无法从自身定型,回退按首个非null元素推断
		// update 2026-11-21 原始类型数组(int[]/long[]等)纳入:经convertArray装箱后同路径定型
		// 绑定(此前非Object[]直落setObject,pg系驱动toString发送报malformed array literal/
		// missing dimension value,真库实测;装箱按包装类定型,char[]按convertArray产物String[]定型)
		if (paramValue instanceof Collection || paramValue.getClass().isArray()) {
			boolean isArray = !(paramValue instanceof Collection);
			Object[] values;
			String type = null;
			if (isArray) {
				Class componentType = paramValue.getClass().getComponentType();
				// convertArray对装箱数组直通零开销,原始类型数组装箱
				values = CollectionUtil.convertArray(paramValue);
				if (componentType != Object.class) {
					type = toBoxedComponentName(componentType).concat("[]");
				}
			} else {
				values = ((Collection) paramValue).toArray();
			}
			if (type == null) {
				for (Object val : values) {
					if (val != null) {
						type = val.getClass().getName().concat("[]");
						break;
					}
				}
			}
			// 将Object[] 转为具体类型的数组(否则会抛异常);无法定型(空Collection/元素全null)置null
			if (type != null) {
				setArray(dbType, conn, pst, paramIndex, BeanUtil.convertArray(values, type));
			} else {
				pst.setNull(paramIndex, java.sql.Types.ARRAY);
			}
			return;
		}
		if (jdbcType != java.sql.Types.NULL) {
			pst.setObject(paramIndex, paramValue, jdbcType);
		} else {
			pst.setObject(paramIndex, paramValue);
		}
	}

	/**
	 * vector向量类型参数赋值,统一转为'[1,2,3]'字符串形式(pgvector、oracle 23ai、mysql heatwave等均支持)
	 * 
	 * @param profile    数据库类型，参见DataSourceUtils.DBType
	 * @param pst        PreparedStatement预编译语句对象
	 * @param paramIndex 参数位置下标(从1开始)
	 * @param value      向量值，支持字符串、数组、集合或驱动专属向量对象
	 * @throws SQLException
	 */
	private static void setVectorValue(DBProfile profile, PreparedStatement pst, int paramIndex, Object value)
			throws SQLException {
		int dbType = profile.getDbType();
		String vectorStr = toVectorString(value);
		// org.pgvector.PGvector、oracle.sql.VECTOR、PGobject等驱动专属对象直接交由驱动解析
		if (vectorStr == null) {
			pst.setObject(paramIndex, value);
			return;
		}
		// update 2026-9-10 postgresql系需要用PGobject明确指定向量类型,避免因参数按varchar发送导致无法隐式转换
		// gaussdb企业版向量类型名为floatvector,其余为vector
		// vastbase G100 3.0(Build9)实测向量类型名同为floatvector:无vector别名
		// (create table vector(3)报type "vector" does not exist,floatvector(3)建表/字符串隐式
		// 写入/文本读回/'[..]'::floatvector cast+nvl包裹全部实测可行)
		String pgTypeName = (profile.getDbType() == DBType.GAUSSDB || profile.getDbType() == DBType.VASTBASE)
				? "floatvector"
				: "vector";
		// update 2026-9-6 实测PGobject不能跨驱动setObject(报Can't infer the SQL type),
		// 按连接URL scheme选择同源驱动的PGobject;无匹配驱动类型对象时回退setObject(str,OTHER)
		// 由服务器按目标列推断(此前按dbType+classpath静态探测,混合驱动场景会错配)
		Object pgObject = profile.isPGFamily() ? getPGobjectByConn(pst, pgTypeName, vectorStr) : null;
		if (pgObject != null) {
			pst.setObject(paramIndex, pgObject);
		} else if (profile.isPGFamily()) {
			pst.setObject(paramIndex, vectorStr, java.sql.Types.OTHER);
		} else {
			pst.setString(paramIndex, vectorStr);
		}
	}

	/**
	 * update 2026-9-16 判定是否为PG系内核方言(PGobject类型包装的适用范围):
	 * 非PG系(mysql/oracle/db2/sqlserver等)直接以字符串绑定,不得构造PGobject
	 * 委托DBProfile.isPGFamily静态白名单(单一事实源,消除逐字拷贝)
	 */
	private static boolean isPGFamily(Integer dbType) {
		return DBProfile.isPGFamily(dbType);
	}

	/**
	 * update 2026-9-6 按连接实际驱动选择同源PGobject包装json/vector/geometry等PG系扩展类型:
	 * 实测PGobject不能跨驱动setObject(pg驱动收到org.opengauss的PGobject报Can't infer the SQL
	 * type, 反向同理);此前按dbType+classpath静态探测的分支在混合驱动场景(如classpath同时有postgresql与
	 * opengauss-jdbc,连接走其一)会错配。以连接JDBC URL的scheme段为准(穿透Hikari等连接池代理),
	 * 对应不上classpath中的驱动类时返回null,由调用方回退setObject(str,Types.OTHER)交服务器按列推断。
	 *
	 * @param pst      预编译语句(取其连接的JDBC URL判定驱动来源)
	 * @param typeName PG扩展类型名(json/jsonb/vector/geometry等)
	 * @param value    字符串形式的类型值
	 * @return 同源驱动的PGobject实例,null表示无匹配驱动类型对象
	 */
	public static Object getPGobjectByConn(PreparedStatement pst, String typeName, String value) {
		try {
			return getPGobjectByConn(pst.getConnection(), typeName, value);
		} catch (Throwable e) {
			return null;
		}
	}

	/**
	 * update 2026-9-6 统筹至DataSourceUtils.getDBProfile(以JDBC URL为key的进程级特征档案,
	 * 含PGobjectHolder反射句柄缓存):取代本类此前独立的URL→holder缓存与解析,解析逻辑 (URL
	 * scheme→同源驱动PGobject类)已迁DataSourceUtils.resolvePGobjectHolder,
	 * PGobjectHolder类提升为DBProfile嵌套类
	 */
	public static Object getPGobjectByConn(Connection conn, String typeName, String value) {
		try {
			DBProfile dbProfile = DataSourceUtils.getDBProfile(conn);
			if (dbProfile == null || dbProfile.getPgObjectHolder() == null) {
				return null;
			}
			// PGobject实例不可跨参数复用(驱动持有引用至execute,批量addBatch复用会串值),每参数新建
			return dbProfile.getPgObjectHolder().create(typeName, value);
		} catch (Throwable e) {
			return null;
		}
	}

	/**
	 * vector向量列回写(upsert等场景通过ResultSet回写)
	 * 
	 * @param profile    数据库类型，参见DataSourceUtils.DBType
	 * @param rs         ResultSet结果集对象
	 * @param columnName 列名称
	 * @param value      向量值，支持字符串、数组、集合或驱动专属向量对象
	 * @throws SQLException
	 */
	public static void updateVectorValue(DBProfile profile, ResultSet rs, String columnName, Object value)
			throws SQLException {
		int dbType = profile.getDbType();
		String vectorStr = toVectorString(value);
		if (vectorStr == null) {
			rs.updateObject(columnName, value);
			return;
		}
		// update 2026-9-6 gaussdb企业版向量类型名为floatvector,其余为vector
		// vastbase G100 3.0实测向量类型名同为floatvector(无vector别名),与setVectorValue同步
		// 按连接URL scheme选同源驱动PGobject,同setVectorValue规避跨驱动错配
		String pgTypeName = (profile.getDbType() == DBType.GAUSSDB || profile.getDbType() == DBType.VASTBASE)
				? "floatvector"
				: "vector";
		Object pgObject = (!profile.isPGFamily() || rs.getStatement() == null) ? null
				: getPGobjectByConn(rs.getStatement().getConnection(), pgTypeName, vectorStr);
		if (pgObject != null) {
			rs.updateObject(columnName, pgObject);
		} else if (dbType == DBType.ORACLE || dbType == DBType.ORACLE11) {
			// update 2026-9-8 实测oracle的rs回写updateObject(string)报ORA-17004,
			// updateString可行(读回为科学计数法文本形态,与读链路一致)
			rs.updateString(columnName, vectorStr);
		} else if (dbType == DBType.SQLSERVER) {
			// update 2026-9-8 实测sqlserver的vector rs回写:12.x驱动字符串报"未使用有效的
			// 十六进制格式"、bytes报"BINARY到vector"均被拒(12.x驱动setter无vector类型
			// 支持);13.4+驱动提供microsoft.sql.Vector类型,以反射构造Vector对象回写
			// (维度数+FLOAT32+浮点数组);构造不可用(旧驱动)时回退字符串交由服务器报原始错误
			Object mssqlVector = buildMssqlVector(vectorStr);
			if (mssqlVector != null) {
				rs.updateObject(columnName, mssqlVector);
			} else {
				rs.updateObject(columnName, vectorStr);
			}
		} else if ((dbType == DBType.MYSQL || dbType == DBType.MYSQL57) && !profile.isOceanBase()) {
			// update 2026-9-7 实测mysql9的rs回写拒绝字符串(vector仅收内部格式:
			// 维度个float32小端直排无头部),updateObject字符串报"cannot be converted";
			// ob的mysql模式排除(vector为字符串隐式转换,updateObject文本直接可用)
			byte[] vectorBytes = toVectorBytes(vectorStr);
			if (vectorBytes != null) {
				rs.updateBytes(columnName, vectorBytes);
			} else {
				rs.updateObject(columnName, vectorStr);
			}
		} else {
			rs.updateObject(columnName, vectorStr);
		}
	}

	/**
	 * 将'[1,2,3]'形式向量文本编码为mysql内部格式字节(维度个float32小端直排,无头部,
	 * 与getBytes读回形态一致),解析失败返回null
	 * 
	 * @param vectorStr 向量文本
	 * @return 内部格式字节,格式不符返回null
	 */
	private static byte[] toVectorBytes(String vectorStr) {
		try {
			String str = vectorStr.trim();
			if (!str.startsWith("[") || !str.endsWith("]")) {
				return null;
			}
			String[] parts = str.substring(1, str.length() - 1).split(",");
			java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(parts.length * 4)
					.order(java.nio.ByteOrder.LITTLE_ENDIAN);
			for (String part : parts) {
				buf.putFloat(Float.parseFloat(part.trim()));
			}
			return buf.array();
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * 将vector向量值转为'[1,2,3]'形式的字符串
	 * 
	 * @param value 向量值，支持字符串、数组、集合类型
	 * @return 返回null表示属于驱动专属向量对象(如org.pgvector.PGvector、oracle.sql.VECTOR),应直接setObject透传
	 */
	private static String toVectorString(Object value) {
		if (value instanceof String) {
			return (String) value;
		}
		StringBuilder buf = new StringBuilder("[");
		boolean hasElement = false;
		if (value instanceof Collection) {
			for (Object item : (Collection) value) {
				bufAppendVectorElement(buf, hasElement, item);
				hasElement = true;
			}
		} else if (value != null && value.getClass().isArray()) {
			int size = java.lang.reflect.Array.getLength(value);
			for (int i = 0; i < size; i++) {
				bufAppendVectorElement(buf, hasElement, java.lang.reflect.Array.get(value, i));
				hasElement = true;
			}
		} else {
			return null;
		}
		buf.append("]");
		return buf.toString();
	}

	/**
	 * 向字符串缓冲中追加vector单个元素(浮点数避免科学计数法表示)
	 * 
	 * @param buf        字符串缓冲区
	 * @param hasElement 是否已有前置元素(决定是否先追加逗号分隔符)
	 * @param item       向量的单个元素值，null抛出IllegalArgumentException
	 */
	private static void bufAppendVectorElement(StringBuilder buf, boolean hasElement, Object item) {
		if (item == null) {
			throw new IllegalArgumentException("the vector type value contains null elements, please check!");
		}
		if (hasElement) {
			buf.append(",");
		}
		if (item instanceof Float) {
			// 通过Float.toString取最短精度表示(避免float提升为double产生精度尾巴),再转为非科学计数法
			buf.append(new BigDecimal(Float.toString((Float) item)).toPlainString());
		} else if (item instanceof Double) {
			buf.append(new BigDecimal(Double.toString((Double) item)).toPlainString());
		} else if (item instanceof BigDecimal) {
			buf.append(((BigDecimal) item).toPlainString());
		} else {
			buf.append(item.toString());
		}
	}

	/**
	 * geometry空间类型参数赋值,统一以WKT字符串为媒介:postgresql系通过PGobject包装,
	 * mysql、h2等setString隐式转换;oracle由驱动层构造SDO_GEOMETRY STRUCT绑定
	 * (SQL层SDO_UTIL.FROM_WKTGEOMETRY遇null参数报ORA-29532且无法覆盖insert/update,
	 * 2026-9-6起废弃SQL层包装,insert/update/merge共用本绑定逻辑), sqlserver需SQL层cast(? as
	 * geometry)配合
	 *
	 * @param profile    数据库类型，参见DataSourceUtils.DBType
	 * @param pst        PreparedStatement预编译语句对象
	 * @param paramIndex 参数位置下标(从1开始)
	 * @param value      空间类型值，支持WKT字符串、JTS Geometry或驱动专属对象
	 * @throws SQLException
	 */
	private static void setGeometryValue(DBProfile profile, PreparedStatement pst, int paramIndex, Object value)
			throws SQLException {
		int dbType = profile.getDbType();
		String geomStr = toGeometryString(value);
		// PGgeometry等驱动专属对象直接透传
		if (geomStr == null) {
			pst.setObject(paramIndex, value);
			return;
		}
		// update 2026-9-6 按连接URL scheme选择同源驱动PGobject(同setVectorValue,规避跨驱动错配)
		Object pgObject = profile.isPGFamily() ? getPGobjectByConn(pst, "geometry", geomStr) : null;
		if (pgObject != null) {
			pst.setObject(paramIndex, pgObject);
		} else if (profile.isPGFamily()) {
			pst.setObject(paramIndex, geomStr, java.sql.Types.OTHER);
		} else if (dbType == DBType.ORACLE || dbType == DBType.ORACLE11) {
			// SDO_GEOMETRY不接受VARCHAR隐式转换(实测ORA-00932),以WKT解析编码后构造驱动STRUCT绑定
			Object sdoValue = buildOracleSdo(pst.getConnection(), geomStr);
			if (sdoValue != null) {
				pst.setObject(paramIndex, sdoValue);
			} else {
				// 无ojdbc/jts或无法识别为空间值时回退setString,交由数据库暴露原始错误
				pst.setString(paramIndex, geomStr);
			}
		} else {
			pst.setString(paramIndex, geomStr);
		}
	}

	/**
	 * 将WKT字符串解析编码为oracle.sql.STRUCT(SDO_GEOMETRY)
	 *
	 * @param conn    数据库连接
	 * @param geomStr WKT/EWKT字符串
	 * @return STRUCT实例,解析或构造失败返回null
	 */
	private static Object buildOracleSdo(Connection conn, String geomStr) {
		Object[] sdoArgs = GeometryTypeUtil.toSdoAttributes(geomStr);
		if (sdoArgs == null) {
			return null;
		}
		return OracleSdoUtil.buildSdoGeometry(conn, (Integer) sdoArgs[0], (Integer) sdoArgs[1], (int[]) sdoArgs[2],
				(double[]) sdoArgs[3]);
	}

	/**
	 * geometry空间列回写(upsert等场景通过ResultSet回写)
	 * 
	 * @param profile    数据库类型，参见DataSourceUtils.DBType
	 * @param rs         ResultSet结果集对象
	 * @param columnName 列名称
	 * @param value      空间类型值，支持WKT字符串、JTS Geometry或驱动专属对象
	 * @throws SQLException
	 */
	public static void updateGeometryValue(DBProfile profile, ResultSet rs, String columnName, Object value)
			throws SQLException {
		int dbType = profile.getDbType();
		String geomStr = toGeometryString(value);
		if (geomStr == null) {
			rs.updateObject(columnName, value);
			return;
		}
		// update 2026-9-6 按连接URL scheme选择同源驱动PGobject(同setVectorValue,规避跨驱动错配)
		Object pgObject = profile.isPGFamily()
				? getPGobjectByConn(rs.getStatement().getConnection(), "geometry", geomStr)
				: null;
		if (pgObject != null) {
			rs.updateObject(columnName, pgObject);
		} else if (dbType == DBType.ORACLE || dbType == DBType.ORACLE11) {
			// 同setGeometryValue,oracle以驱动层STRUCT绑定,string直写会报ORA-00932
			Object sdoValue = buildOracleSdo(rs.getStatement().getConnection(), geomStr);
			if (sdoValue != null) {
				rs.updateObject(columnName, sdoValue);
			} else {
				rs.updateObject(columnName, geomStr);
			}
		} else if (dbType == DBType.SQLSERVER) {
			// update 2026-9-8 实测rs回写:字符串报"未使用有效的十六进制格式";驱动内部
			// Geometry对象updateObject报"GEOMETRY到udt"转换不被setter识别;以
			// Geometry.parse(wkt).serialize()产内部格式字节经updateBytes回写(实测
			// updateRow落库STAsText正确);序列化不可用时回退字符串交由服务器报原始错误
			byte[] mssqlGeomBytes = buildMssqlGeometryBytes(geomStr);
			if (mssqlGeomBytes != null) {
				rs.updateBytes(columnName, mssqlGeomBytes);
			} else {
				rs.updateObject(columnName, geomStr);
			}
		} else if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.OCEANBASE
				|| profile.isOceanBase()) {
			// update 2026-9-9 实测mysql9的rs回写拒绝字符串(geometry仅收内部格式:
			// 4字节小端SRID前缀+小端WKB),编码失败回退字符串交由服务器报原始错误;
			// 实测ob同样:rs回写字符串报"Cannot get geometry object",
			// 内部格式字节updateBytes回写实测落库正确(ST_AsText回读一致),ob纳入本分支
			// 编码下沉JtsGeometryCodec经hasJts门控(本类不得含JTS符号引用)
			byte[] geomBytes = GeometryTypeUtil.wktToMysqlInternalBytes(geomStr);
			if (geomBytes != null) {
				rs.updateBytes(columnName, geomBytes);
			} else {
				rs.updateObject(columnName, geomStr);
			}
		} else {
			rs.updateObject(columnName, geomStr);
		}
	}

	/**
	 * uuid列回写(updateSaveFetch/upsert等场景通过ResultSet回写)
	 * <p>
	 * 与setParamValue/setNullParam的uuid口径一致:pg内核系/h2原生uuid列以rs.updateObject(col,java.util.UUID)
	 * 按JDBC原生uuid映射(真库实证CONCUR_UPDATABLE结果集上updateString、updateObject(str)、
	 * updateObject(str,OTHER)均报"column is of type uuid but expression is of type
	 * character varying",
	 * 唯updateObject(UUID)可行);其余目标uuid为varchar(36)/char(36)/uniqueidentifier承载列,updateString即正确。
	 * 此前resultUpdate无UUID分派,String承载uuid落常规String分支updateString,pg原生uuid列updateRow报类型不匹配。
	 * </p>
	 *
	 * @param profile    数据库类型档案
	 * @param rs         ResultSet结果集对象
	 * @param columnName 列名称
	 * @param value      uuid值,支持字符串或java.util.UUID
	 * @throws SQLException
	 */
	public static void updateUuidValue(DBProfile profile, ResultSet rs, String columnName, Object value)
			throws SQLException {
		String uuidStr = value.toString();
		int dbType = profile.getDbType();
		if (NativeTypeUtils.isPgKernel(dbType) || dbType == DBType.H2) {
			rs.updateObject(columnName, toUuidValue(value));
		} else if (dbType == DBType.SQLSERVER) {
			// UNIQUEIDENTIFIER原生GUID须36位规范形,与insert口径一致(32位规范化后回写)
			rs.updateString(columnName, toUuidValue(value).toString());
		} else {
			rs.updateString(columnName, uuidStr);
		}
	}

	/**
	 * update 2026-11-22 uuid值归一为java.util.UUID:兼容36位带连字符规范形与32位无连字符hex
	 * (框架IdUtil.getUUID()/strategy="uuid"生成形态),后者补连字符后再fromString——此前直接
	 * fromString(32位)抛IllegalArgumentException,32位生成值无法进pg/h2原生uuid列。
	 * 值本为java.util.UUID时直接返回;非法格式仍由fromString响亮报错。
	 *
	 * @param value uuid值,字符串(32/36位)或java.util.UUID
	 * @return java.util.UUID实例
	 */
	public static java.util.UUID toUuidValue(Object value) {
		if (value instanceof java.util.UUID) {
			return (java.util.UUID) value;
		}
		String str = value.toString().trim();
		if (str.length() == 32 && str.indexOf('-') < 0) {
			str = str.substring(0, 8) + "-" + str.substring(8, 12) + "-" + str.substring(12, 16) + "-"
					+ str.substring(16, 20) + "-" + str.substring(20);
		}
		return java.util.UUID.fromString(str);
	}

	/**
	 * 以mssql-jdbc 13.4+内置的microsoft.sql.Vector构造类型化向量对象(rs回写用):
	 * Vector(dimensionCount, VectorDimensionType.FLOAT32, Float[]);12.x驱动无此类
	 * (setter对字符串/字节均拒vector列),反射构造失败返回null由调用方回退
	 *
	 * @param vectorStr 向量文本形如[1,2,3]
	 * @return microsoft.sql.Vector实例,驱动不支持或解析失败返回null
	 */
	private static Object buildMssqlVector(String vectorStr) {
		try {
			if (MSSQL_VECTOR_CONSTRUCTOR == null) {
				return null;
			}
			String body = vectorStr.trim();
			if (body.startsWith("[")) {
				body = body.substring(1);
			}
			if (body.endsWith("]")) {
				body = body.substring(0, body.length() - 1);
			}
			String[] parts = body.split(",");
			int n = parts.length;
			Float[] data = new Float[n];
			for (int i = 0; i < n; i++) {
				data[i] = Float.parseFloat(parts[i].trim());
			}
			return MSSQL_VECTOR_CONSTRUCTOR.newInstance(n, MSSQL_VECTOR_FLOAT32, data);
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * 以mssql-jdbc内置的com.microsoft.sqlserver.jdbc.Geometry.parse将WKT文本构造为
	 * 内部格式字节(rs回写用),Geometry对象直接updateObject报"GEOMETRY到udt"不被setter
	 * 识别,须serialize()产字节经updateBytes回写;驱动不在classpath或解析失败返回null
	 *
	 * @param wkt WKT文本
	 * @return 内部格式字节,失败返回null
	 */
	private static byte[] buildMssqlGeometryBytes(String wkt) {
		try {
			if (MSSQL_GEOMETRY_PARSE == null || MSSQL_GEOMETRY_SERIALIZE == null) {
				return null;
			}
			Object geom = MSSQL_GEOMETRY_PARSE.invoke(null, wkt);
			return (byte[]) MSSQL_GEOMETRY_SERIALIZE.invoke(geom);
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * 提取geometry值的WKT字符串:字符串原样透传,JTS Geometry对象转WKT
	 * (jts-core为可选依赖,无JTS或非Geometry对象返回null交由驱动透传)
	 * 
	 * @param value 空间类型值，可为WKT字符串、JTS Geometry或驱动专属对象
	 * @return WKT字符串，无法转换时返回null
	 */
	private static String toGeometryString(Object value) {
		if (value instanceof String) {
			return (String) value;
		}
		return GeometryTypeUtil.toWKT(value);
	}

	/**
	 * update 2026-11-21 数组组件类型对应的定型名称:原始类型映射包装类名
	 * (char特殊:CollectionUtil.convertArray(char[])装箱产物为String[],按String定型与之一致),
	 * 非原始类型原样返回全限定名
	 *
	 * @param componentType 数组组件类型(int.class、String.class等)
	 * @return 定型用的组件类型全限定名(如java.lang.Integer)
	 */
	private static String toBoxedComponentName(Class componentType) {
		if (!componentType.isPrimitive()) {
			return componentType.getName();
		}
		if (componentType == int.class) {
			return Integer.class.getName();
		}
		if (componentType == long.class) {
			return Long.class.getName();
		}
		if (componentType == double.class) {
			return Double.class.getName();
		}
		if (componentType == float.class) {
			return Float.class.getName();
		}
		if (componentType == boolean.class) {
			return Boolean.class.getName();
		}
		if (componentType == short.class) {
			return Short.class.getName();
		}
		if (componentType == byte.class) {
			return Byte.class.getName();
		}
		if (componentType == char.class) {
			return String.class.getName();
		}
		return componentType.getName();
	}

	/**
	 * setArray gaussdb 必须要通过conn构造Array
	 *
	 * @param dbType     数据库类型，参见DataSourceUtils.DBType
	 * @param conn       数据库连接对象(gaussdb系构造Array必须)
	 * @param pst        PreparedStatement预编译语句对象
	 * @param paramIndex 参数位置下标(从1开始)
	 * @param paramValue 数组类型参数值(如Integer[]、String[])
	 * @throws SQLException
	 */
	private static void setArray(Integer dbType, Connection conn, PreparedStatement pst, int paramIndex,
			Object paramValue) throws SQLException {
		// update 2026-11-21 kingbase纳入createArrayOf分支:KES为pg内核系,其驱动setObject(数组,
		// Types.ARRAY)报"Cannot cast an instance of [Ljava.lang.Integer; to type
		// Types.ARRAY"
		// (真库实测),conn.createArrayOf为可用路径
		// update 2026-11-21 类型名统一小写pg规范名(integer/varchar/numeric/bigint/float):
		// gaussdb华为驱动/openGauss/kingbase/vastbase四引擎真库矩阵实证小写全通;大写VARCHAR/NUMERIC
		// 在华为驱动报"Unable to find server array type"(按typname精确匹配),NUMBER为oracle别名
		// og/kingbase拒绝、vastbase的number[]无法赋给numeric[]列(此前BigDecimal[]在该分支普遍不可绑定)
		if (dbType == DBType.GAUSSDB || dbType == DBType.MOGDB || dbType == DBType.OPENGAUSS
				|| dbType == DBType.VASTBASE || dbType == DBType.STARDB || dbType == DBType.OSCAR
				|| dbType == DBType.KINGBASE) {
			if (paramValue instanceof Integer[]) {
				Array array = conn.createArrayOf("integer", (Integer[]) paramValue);
				pst.setArray(paramIndex, array);
			} else if (paramValue instanceof String[]) {
				Array array = conn.createArrayOf("varchar", (String[]) paramValue);
				pst.setArray(paramIndex, array);
			} else if (paramValue instanceof BigDecimal[]) {
				Array array = conn.createArrayOf("numeric", (BigDecimal[]) paramValue);
				pst.setArray(paramIndex, array);
			} else if (paramValue instanceof BigInteger[]) {
				Array array = conn.createArrayOf("bigint", (BigInteger[]) paramValue);
				pst.setArray(paramIndex, array);
			} else if (paramValue instanceof Float[]) {
				Array array = conn.createArrayOf("float", (Float[]) paramValue);
				pst.setArray(paramIndex, array);
			} else if (paramValue instanceof Long[]) {
				// update 2026-11-10
				// INTEGER→BIGINT:与SqlUtilsExt.setArray(ResultSet回写路径)及BigInteger[]口径对齐,
				// openGauss真库实测int4数组无法承载long范围值(4000000000报out of range),回写路径BIGINT则成功
				Array array = conn.createArrayOf("bigint", (Long[]) paramValue);
				pst.setArray(paramIndex, array);
			} else if (paramValue instanceof Double[]) {
				// update 2026-11-21 Double[]/Boolean[]/Short[]补入:此前落else setObject(x,ARRAY),
				// 华为驱动/kingbase报Cannot cast(og/vastbase绑定侥幸可用但回写路径四引擎均失败),
				// float8/bool/int2四引擎绑定+回写真库矩阵24红→24绿实证;double[]/boolean[]/short[]
				// 原始参数经processParam装箱后亦到达此处
				Array array = conn.createArrayOf("float8", (Double[]) paramValue);
				pst.setArray(paramIndex, array);
			} else if (paramValue instanceof Boolean[]) {
				Array array = conn.createArrayOf("bool", (Boolean[]) paramValue);
				pst.setArray(paramIndex, array);
			} else if (paramValue instanceof Short[]) {
				Array array = conn.createArrayOf("int2", (Short[]) paramValue);
				pst.setArray(paramIndex, array);
			} else {
				pst.setObject(paramIndex, paramValue, java.sql.Types.ARRAY);
			}
		} else {
			pst.setObject(paramIndex, paramValue, java.sql.Types.ARRAY);
		}
	}

	/**
	 * 提供数据查询结果集转java对象的反射处理，以java VO集合形式返回
	 * 
	 * @param dbType            数据库类型，参见DataSourceUtils.DBType(扩展类型列读取策略分派用)
	 * @param typeHandler       自定义类型处理器，非null时优先通过其完成列值转换
	 * @param rs                ResultSet结果集对象
	 * @param voClass           目标VO对象类型
	 * @param ignoreAllEmptySet true表示整行数据全为空值时跳过不构造VO对象
	 * @param columnFieldMap    数据库列名与对象属性的对照映射，null或空时按列名去除下划线映射
	 * @return VO对象集合
	 * @throws Exception
	 */
	private static List reflectResultToVO(Integer dbType, TypeHandler typeHandler, DecryptHandler decryptHandler,
			ResultSet rs, Class voClass, boolean ignoreAllEmptySet, HashMap<String, String> columnFieldMap)
			throws Exception {
		List resultList = new ArrayList();
		// 提取数据预警阈值
		int warnThresholds = SqlToyConstants.getWarnThresholds();
		// 是否超出阈值
		boolean warnLimit = false;
		// 最大阀值
		long maxThresholds = SqlToyConstants.getMaxThresholds();
		boolean maxLimit = false;
		// 最大值要大于等于警告阀值
		if (maxThresholds > 1 && maxThresholds <= warnThresholds) {
			maxThresholds = warnThresholds;
		}
		// rs 中的列名称
		String[][] columnLabelAndTypes = getColumnLabelAndTypes(rs.getMetaData());
		String[] columnNames = columnLabelAndTypes[0];
		String[] columnTypes = columnLabelAndTypes[1];
		// update 2026-9-9 复用Map路径(processResultRow)的列读取策略预分类:oracle的JSON/VECTOR列
		// getObject直接抛ORA-17004/18722须TEXT_READ文本化读取,sqlserver/mysql系的vector/geometry
		// 读回byte[]须EXT_BYTE按列类型解码,此前VO直映射路径未接入导致查询失败或byte[]静默乱码
		int[] columnKinds = ResultUtils.buildColumnKinds(dbType, columnTypes);
		// 组织vo中对应的属性
		String[] fields = new String[columnNames.length];
		// update 2020-12-24 增加映射对象时属性映射关系提取
		boolean hasMap = (columnFieldMap == null || columnFieldMap.isEmpty()) ? false : true;
		// 剔除下划线
		for (int i = 0; i < fields.length; i++) {
			fields[i] = columnNames[i].toLowerCase(Locale.ROOT);
			// 存在pojo中属性跟数据库字段名称有对照映射关系的
			if (hasMap) {
				if (columnFieldMap.containsKey(fields[i])) {
					fields[i] = columnFieldMap.get(fields[i]);
				} else {
					fields[i] = fields[i].replace("_", "");
				}
			} else {
				fields[i] = fields[i].replace("_", "");
			}
		}
		// 匹配对应的set方法
		Method[] setMethods = BeanUtil.matchSetMethods(voClass, fields);
		// set方法对应参数的类型,并全部转为小写
		String[] propTypes = new String[setMethods.length];
		int[] propTypeValues = new int[setMethods.length];
		int[] propertySqlTypes = new int[setMethods.length];
		Class[] genericTypes = new Class[setMethods.length];
		Map<String, Integer> fieldTypeMap = BeanUtil.getClassFieldMap(voClass, fields);
		Type[] types;
		Class methodType;
		String tmpStr;
		for (int i = 0; i < propTypes.length; i++) {
			propertySqlTypes[i] = java.sql.Types.OTHER;
			if (setMethods[i] != null) {
				methodType = setMethods[i].getParameterTypes()[0];
				propTypes[i] = methodType.getTypeName();
				propTypeValues[i] = DataType.getType(methodType);
				if (fields[i] != null) {
					tmpStr = fields[i].toLowerCase(Locale.ROOT);
					if (fieldTypeMap.containsKey(tmpStr)) {
						propertySqlTypes[i] = fieldTypeMap.get(tmpStr);
					} else if (columnTypes[i] != null) {
						tmpStr = columnTypes[i].toUpperCase(Locale.ROOT);
						if (tmpStr.equals("JSON")) {
							propertySqlTypes[i] = JdbcTypes.JSON;
						} else if (tmpStr.equals("JSONB")) {
							propertySqlTypes[i] = JdbcTypes.JSONB;
						} else if (tmpStr.equals("GEOMETRY")) {
							propertySqlTypes[i] = JdbcTypes.GEOMETRY;
						} else if (tmpStr.equals("UUID")) {
							propertySqlTypes[i] = JdbcTypes.UUID;
						} else if (tmpStr.equals("VECTOR") || tmpStr.equals("FLOATVECTOR")) {
							// floatvector为gaussdb企业版的向量类型名
							propertySqlTypes[i] = JdbcTypes.VECTOR;
						} else if (GeometryTypeUtil.isGeometryTypeName(tmpStr)) {
							// geometry空间类型(含mysql的POINT等子类型名)
							propertySqlTypes[i] = JdbcTypes.GEOMETRY;
						}
					}
				}
				types = setMethods[i].getGenericParameterTypes();
				if (types.length > 0 && (types[0] instanceof ParameterizedType)) {
					genericTypes[i] = (Class) ((ParameterizedType) types[0]).getActualTypeArguments()[0];
				}
			}
		}
		int index = 0;
		// 循环通过java reflection将rs中的值映射到VO中
		Object rowData;
		while (rs.next()) {
			rowData = reflectResultRowToVOClass(dbType, typeHandler, decryptHandler, rs, columnNames, columnTypes,
					columnKinds, propertySqlTypes, setMethods, propTypeValues, propTypes, genericTypes, voClass,
					ignoreAllEmptySet);
			if (rowData != null) {
				resultList.add(rowData);
			}
			index++;
			// 存在超出25000条数据的查询
			if (index == warnThresholds) {
				warnLimit = true;
			}
			// 超出最大提取数据阀值,直接终止数据提取
			if (index == maxThresholds) {
				maxLimit = true;
				break;
			}
		}
		// 提醒实际提取数量
		if (warnLimit) {
			logger.warn("Large Result:class={},total={}>={}", voClass.getName(), index, warnThresholds);
		}
		// 提醒实际提取数量
		if (maxLimit) {
			logger.warn("Large Result:class={},total:{}>={}", voClass.getName(), index, maxThresholds);
		}
		return resultList;
	}

	/**
	 * 提供数据查询结果集转java对象的反射处理，以java VO集合形式返回
	 * 
	 * @param dbType            数据库类型，参见DataSourceUtils.DBType(扩展类型列读取策略与归一化分派用)
	 * @param typeHandler       自定义类型处理器，非null时优先通过其完成列值转换
	 * @param decryptHandler    解密
	 * @param rs                当前行ResultSet结果集(已调用next定位)
	 * @param columnLabels      结果集列名称数组(原始label未做大小写处理,与rs列下标i+1一一对齐,仅用于解密列判断)
	 * @param columnTypes       列元数据类型名数组(与columnLabels同下标,EXT_BYTE列解码判定用)
	 * @param columnKinds       列读取策略标记数组(ResultUtils.buildColumnKinds预分类结果)
	 * @param propertySqlTypes  jdbcTypes.JSON 等
	 * @param setMethods        VO属性对应的setter方法数组，与列一一对应
	 * @param propTypeValues    对应类型int值
	 * @param propTypes         没有做大小写处理
	 * @param genericTypes      setter参数的泛型实际类型数组(如List<String>的String)
	 * @param voClass           目标VO对象类型
	 * @param ignoreAllEmptySet true表示整行数据全为空值时返回null不构造VO对象
	 * @return 当前行映射成的VO对象，整行为空且ignoreAllEmptySet为true返回null
	 * @throws Exception
	 */
	private static Object reflectResultRowToVOClass(Integer dbType, TypeHandler typeHandler,
			DecryptHandler decryptHandler, ResultSet rs, String[] columnLabels, String[] columnTypes, int[] columnKinds,
			int[] propertySqlTypes, Method[] setMethods, int[] propTypeValues, String[] propTypes, Class[] genericTypes,
			Class voClass, boolean ignoreAllEmptySet) throws Exception {
		// update 2026-9-14 根据匹配的字段通过java reflection将rs中的值映射到VO中
		// 走BeanUtil.newBean的无参构造器缓存(原逐行getDeclaredConstructor做反射成员查找)
		Object bean = BeanUtil.newBean(voClass);
		Object fieldValue;
		boolean allNull = true;
		Method method;
		// 已经小写
		String typeName;
		String label;
		int typeValue;
		int columnJdbcType;
		for (int i = 0, n = columnLabels.length; i < n; i++) {
			label = columnLabels[i];
			columnJdbcType = propertySqlTypes[i];
			method = setMethods[i];
			typeName = propTypes[i];
			typeValue = propTypeValues[i];
			if (method != null) {
				// update 2026-9-9 按下标取值(与labelNames同下标,驱动按下标直达,按label需查找)
				// fieldValue = rs.getObject(label);
				// TEXT_READ列文本化读取(oracle的JSON/VECTOR列getObject直接抛错),
				// getObject/getString均不可用而getBytes即文本),取值后统一经扩展类型归一化
				// (byte[]形态按列类型解码),与Map路径processResultRow对齐
				int kind = (columnKinds == null) ? ResultUtils.COLUMN_NORMAL : columnKinds[i];
				if (kind == ResultUtils.COLUMN_TEXT_READ) {
					fieldValue = rs.getString(i + 1);
				} else {
					fieldValue = rs.getObject(i + 1);
				}
				if (null != fieldValue) {
					// update 2026-9-11 java.sql.Array经normalizeExtTypeValue归一为原生java数组
					// (保结构),目标形态转换由下方convertType按属性类型分派(String→'[a,b]'文本、
					// List/Set/数组→元素级转换),此处无需按目标类型区分
					fieldValue = ResultUtils.normalizeExtTypeValue(fieldValue, dbType,
							(kind == ResultUtils.COLUMN_EXT_BYTE) ? columnTypes[i] : null);
					if (decryptHandler != null) {
						fieldValue = decryptHandler.decrypt(label, fieldValue);
					}
					allNull = false;
					method.invoke(bean, BeanUtil.convertType(typeHandler, fieldValue, columnJdbcType, typeValue,
							typeName, genericTypes[i]));
				}
			}
		}
		if (allNull && ignoreAllEmptySet) {
			return null;
		}
		return bean;
	}

	/**
	 * 获取ResultSet 里面的列名称和类型
	 * 
	 * @param rsmd 结果集元数据对象
	 * @return 二维数组，[0]为列名称数组，[1]为列类型名称数组
	 * @throws SQLException
	 */
	private static String[][] getColumnLabelAndTypes(ResultSetMetaData rsmd) throws SQLException {
		int fieldCnt = rsmd.getColumnCount();
		String[][] columnLabelAndTypes = new String[2][fieldCnt];
		for (int i = 1; i < fieldCnt + 1; i++) {
			// update 2026-11-12 防御驱动null列标签(MySQL对select ''返回null),下游toLowerCase会NPE,归一为空串
			String colLabel = rsmd.getColumnLabel(i);
			columnLabelAndTypes[0][i - 1] = (colLabel == null) ? "" : colLabel;
			columnLabelAndTypes[1][i - 1] = rsmd.getColumnTypeName(i);
		}
		return columnLabelAndTypes;
	}

	/**
	 * 安静关闭 JDBC/AutoCloseable 资源(ResultSet/Statement/Connection 等)。
	 * <p>
	 * 失败不向外抛:Connection 关闭失败用 warn(可能泄漏连接,必须可见);ResultSet/Statement
	 * 关闭失败通常是连接异常的次生结果,用 debug 避免逐查询日志风暴。
	 * </p>
	 *
	 * @param closeables 可关闭资源,null 元素跳过
	 */
	public static void closeQuietly(AutoCloseable... closeables) {
		if (closeables == null) {
			return;
		}
		for (AutoCloseable closeable : closeables) {
			if (closeable == null) {
				continue;
			}
			try {
				closeable.close();
			} catch (Exception e) {
				if (closeable instanceof Connection) {
					logger.warn("close connection failed: {}", closeable.getClass().getName(), e);
				} else {
					logger.debug("close resource failed: {}", closeable.getClass().getName(), e);
				}
			}
		}
	}

	/**
	 * 安静回滚连接。失败 warn 记堆栈、不向外抛(调用方通常已在抛出业务异常)。
	 *
	 * @param conn 数据库连接,null 跳过
	 */
	public static void rollbackQuietly(Connection conn) {
		if (conn == null) {
			return;
		}
		try {
			conn.rollback();
		} catch (SQLException e) {
			logger.warn("rollbackQuietly failed, transaction state may be inconsistent", e);
		}
	}

	/**
	 * 提供统一的ResultSet, PreparedStatemenet 关闭功能
	 *
	 * @param userData                       传给回调处理器的输入数据
	 * @param pst                            PreparedStatement预编译语句对象，执行完毕后关闭
	 * @param rs                             ResultSet结果集对象，执行完毕后关闭
	 * @param preparedStatementResultHandler 结果处理回调接口，执行具体业务并返回结果
	 * @return 回调处理器返回的处理结果
	 * @throws Exception
	 */
	public static Object preparedStatementProcess(Object userData, PreparedStatement pst, ResultSet rs,
			PreparedStatementResultHandler preparedStatementResultHandler) throws Exception {
		try {
			preparedStatementResultHandler.execute(userData, pst, rs);
		} catch (Exception se) {
			logger.error(se.getMessage(), se);
			throw se;
		} finally {
			// rs与pst独立关闭:原合并形态下rs.close()抛SQLException会跳过pst.close()
			closeQuietly(rs, pst);
		}
		return preparedStatementResultHandler.getResult();
	}

	/**
	 * 提供统一的ResultSet, callableStatement 关闭功能
	 * 
	 * @param userData                       传给回调处理器的输入数据
	 * @param pst                            CallableStatement存储过程调用语句对象，执行完毕后关闭
	 * @param rs                             ResultSet结果集对象，执行完毕后关闭
	 * @param callableStatementResultHandler 结果处理回调接口，执行具体业务并返回结果
	 * @return 回调处理器返回的处理结果
	 * @throws Exception
	 */
	public static Object callableStatementProcess(Object userData, CallableStatement pst, ResultSet rs,
			CallableStatementResultHandler callableStatementResultHandler) throws Exception {
		try {
			callableStatementResultHandler.execute(userData, pst, rs);
		} catch (Exception se) {
			logger.error(se.getMessage(), se);
			throw se;
		} finally {
			// 与preparedStatementProcess同口径:独立安静关闭,避免 rs 失败跳过 pst
			closeQuietly(rs, pst);
		}
		return callableStatementResultHandler.getResult();
	}


	/**
	 * 剔除sql中的注释(提供三种形态的注释剔除)
	 * 
	 * @param sql 原始sql语句，空白时原样返回
	 * @return 剔除<!-- -->、斜杠星注释和--三种注释(保留oracle hint)并去除末尾分号后的sql语句
	 */
	public static String clearMark(String sql) {
		return clearMark(sql, false);
	}

	/**
	 * @description 按出现顺序剔除行、块和HTML注释，保留hint与可执行注释。
	 *              单引号、双引号和反引号内的内容原样保留。
	 *              末尾空白、分号和逗号仅在整句入口清理。
	 * @param sql             原始sql
	 * @param backslashEscape true时单引号内的\'为转义(mysql系)
	 * @return 剔除注释后的sql
	 */
	public static String clearMark(String sql, boolean backslashEscape) {
		return clearMark(sql, backslashEscape, DBType.UNDEFINE);
	}

	/**
	 * 按已知方言的块注释规则剔除注释，SQL Server和PostgreSQL支持嵌套块注释。
	 * <p>
	 * 字符串、注释和动态段的正确闭合由使用方负责。行注释处理至行尾，
	 * 与注释同行的动态段结束符也会被清理。动态段内的标点保留，由使用方组织完整SQL。
	 *
	 * @param sql             原始sql
	 * @param backslashEscape 是否按反斜杠识别引号转义
	 * @param dbType          数据库类型
	 * @return 剔除注释并完成整句收尾的sql
	 */
	public static String clearMark(String sql, boolean backslashEscape, int dbType) {
		if (StringUtil.isBlank(sql)) {
			return sql;
		}
		String cleaned = processSqlComments(sql, backslashEscape, dbType, false);
		// 只裁剪整条 SQL 的末尾，保留 #[...] 内作者写入的空白和标点。
		int end = cleaned.length();
		while (end > 0 && Character.isWhitespace(cleaned.charAt(end - 1))) {
			end--;
		}
		if (end > 0 && (cleaned.charAt(end - 1) == ';' || cleaned.charAt(end - 1) == ',')) {
			end--;
		}
		return cleaned.substring(0, end);
	}

	/**
	 * 将普通注释替换为等长空白，保留扫描结果与原 SQL 的位置对应。
	 */
	public static String maskSqlComments(String sql, boolean backslashEscape, int dbType) {
		return processSqlComments(sql, backslashEscape, dbType, true);
	}

	private static String processSqlComments(String sql, boolean backslashEscape, int dbType, boolean mask) {
		boolean mysql = dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.TIDB
				|| dbType == DBType.DORIS || dbType == DBType.STARROCKS;
		if (sql == null || (!sql.contains("--") && !sql.contains("/*") && !(mysql && sql.contains("#")))) {
			return sql;
		}
		StringBuilder result = new StringBuilder(sql.length());
		boolean nested = dbType == DBType.SQLSERVER || dbType == DBType.POSTGRESQL
				|| dbType == DBType.POSTGRESQL14;
		int index = 0;
		while (index < sql.length()) {
			char current = sql.charAt(index);
			int quoteEnd = findSqlQuoteEnd(sql, index, backslashEscape, dbType);
			if (quoteEnd > index) {
				result.append(sql, index, quoteEnd);
				index = quoteEnd;
				continue;
			}
			int end;
			boolean hashComment = mysql && current == '#'
					&& (index + 1 == sql.length() || (sql.charAt(index + 1) != '[' && sql.charAt(index + 1) != '{'));
			if (sql.startsWith("--", index) || hashComment) {
				end = index + (hashComment ? 1 : 2);
				while (end < sql.length() && sql.charAt(end) != '\n' && sql.charAt(end) != '\r') {
					end++;
				}
			} else if (sql.startsWith("/*", index) || sql.startsWith("<!--", index)) {
				boolean html = current == '<';
				int close = html ? sql.indexOf("-->", index + 4)
						: nested ? findNestedBlockCommentEnd(sql, index + 2) : sql.indexOf("*/", index + 2);
				end = close + (html ? 3 : 2);
				if (close < 0) {
					result.append(current);
					index++;
					continue;
				}
				if (!html && (sql.charAt(index + 2) == '+' || sql.charAt(index + 2) == '!')) {
					result.append(sql, index, end);
					index = end;
					continue;
				}
			} else {
				result.append(current);
				index++;
				continue;
			}
			result.append(mask ? BLANK.repeat(end - index) : BLANK);
			index = end;
		}
		return result.toString();
	}

	/** 将字符串和引号标识符掩为等长空白，供 SQL 结构及函数扫描使用。动态段内的 SQL 继续参与扫描。 */
	public static String maskSqlQuotes(String sql, boolean backslashEscape, int dbType) {
		// update 2026-12-13 快速通道:不含任何可起引字符('、"、`、[、$tag$、e'、q')时必然无需掩码,直接返回原引用;
		// 判断放在入口而非扫描方法内部,扫描方法(含字面量时的热路径)的代码形态保持不变
		if (sql.indexOf('\'') == -1 && sql.indexOf('$') == -1 && sql.indexOf('"') == -1 && sql.indexOf('`') == -1
				&& sql.indexOf('[') == -1) {
			return sql;
		}
		return maskSqlQuotes(sql, backslashEscape, dbType, true);
	}

	/** 参数扫描保留单引号边界及标识符，兼容动态 SQL 和循环参数的既有扫描方式。 */
	public static String maskSqlLiterals(String sql, boolean backslashEscape) {
		// update 2026-12-13 快速通道:可起引字符只有'、$tag$、e'、q'(均含'或$),两者皆无时必然无需掩码,直接返回原引用,
		// 免除常规sql的逐字符扫描(保持原SqlConfigParseUtils.maskLiterals"无单引号直接返回、零开销"的约定)
		if (sql.indexOf('\'') == -1 && sql.indexOf('$') == -1) {
			return sql;
		}
		return maskSqlQuotes(sql, backslashEscape, DBType.UNDEFINE, false);
	}

	private static String maskSqlQuotes(String sql, boolean backslashEscape, int dbType, boolean identifiers) {
		char[] masked = null;
		int index = 0;
		while (index < sql.length()) {
			char current = sql.charAt(index);
			if (!identifiers && (current == '"' || current == '`' || current == '[')) {
				index++;
				continue;
			}
			int end = findSqlQuoteEnd(sql, index, backslashEscape, dbType);
			if (end > index) {
				if (masked == null) {
					masked = sql.toCharArray();
				}
				Arrays.fill(masked, index, end, ' ');
				if (!identifiers && current != '$') {
					masked[current == '\'' ? index : index + 1] = '\'';
					masked[end - 1] = '\'';
				}
				index = end;
			} else {
				if (!identifiers && current == '\'') {
					if (masked == null) {
						masked = sql.toCharArray();
					}
					Arrays.fill(masked, index + 1, sql.length(), ' ');
					break;
				}
				index++;
			}
		}
		return masked == null ? sql : new String(masked);
	}

	private static int findSqlQuoteEnd(String sql, int start, boolean backslashEscape, int dbType) {
		char current = sql.charAt(start);
		if (isEscapeStringStart(sql, start)) {
			return findQuotedEnd(sql, start + 1, '\'', true);
		}
		if (current == '$' && (start == 0 || !Character.isJavaIdentifierPart(sql.codePointBefore(start)))) {
			return findDollarQuoteEnd(sql, start);
		}
		if ((current == 'q' || current == 'Q') && start + 1 < sql.length() && sql.charAt(start + 1) == '\''
				&& (start == 0 || !Character.isJavaIdentifierPart(sql.codePointBefore(start)))) {
			return findQQuoteEnd(sql, start);
		}
		if (current == '\'' || current == '"' || current == '`') {
			return findQuotedEnd(sql, start, current, backslashEscape);
		}
		if (current == '[' && (dbType == DBType.SQLSERVER || dbType == DBType.SQLITE)
				&& (start == 0 || sql.charAt(start - 1) != '#')) {
			// :items[i][j] 是框架参数下标，相邻的 ]] 不能按标识符转义跨过动态段。
			int parameterStart = start;
			while (parameterStart > 0 && (Character.isJavaIdentifierPart(sql.charAt(parameterStart - 1))
					|| sql.charAt(parameterStart - 1) == '[' || sql.charAt(parameterStart - 1) == ']')) {
				parameterStart--;
			}
			if (parameterStart > 0 && sql.charAt(parameterStart - 1) == ':') {
				return -1;
			}
			return findQuotedEnd(sql, start, ']', false);
		}
		return -1;
	}

	private static int findNestedBlockCommentEnd(String sql, int from) {
		int depth = 1;
		for (int i = from; i + 1 < sql.length(); i++) {
			char current = sql.charAt(i);
			char next = sql.charAt(i + 1);
			if (current == '/' && next == '*') {
				depth++;
				i++;
			} else if (current == '*' && next == '/') {
				if (--depth == 0) {
					return i;
				}
				i++;
			}
		}
		return -1;
	}

	/**
	 * @description 估算向sql尾部追加子句(limit/offset、top、随机、原始sql结束标记等)前所需的分隔符:
	 *              末行存在未被引号/方括号包裹的--行注释时返回"\n",避免追加内容被行注释吞掉
	 *              (典型:旁路new SqlToyConfig(id, rawSql)未经过clearMark);其余情况返回" ",
	 *              与历史拼接文本保持一致。只影响空白,不改变sql语义
	 *              <p>
	 *              对mysql \'转义、PostgreSQL $tag$、Oracle q'...'等本方法无法精确解析的方言字面量,
	 *              只要末行含--就保守返回"\n"(多补一个换行只影响空白;漏判才会导致追加子句被注释吞掉)
	 *              </p>
	 * @param sql 已拼装的sql
	 * @return "\n" 或 " "
	 */
	public static String sqlTailSeparator(String sql) {
		if (sql == null || sql.isEmpty()) {
			return " ";
		}
		int n = sql.length();
		// 只看最后一行(以\n切分,单独的\r按行内字符处理:多补一个换行无害,漏判行注释才会出问题)
		int start = sql.lastIndexOf('\n') + 1;
		char quote = 0;
		boolean bracket = false;
		boolean block = false;
		for (int i = start; i < n; i++) {
			char c = sql.charAt(i);
			if (quote != 0) {
				if (c == quote) {
					if (i + 1 < n && sql.charAt(i + 1) == quote) {
						i++;
					} else {
						quote = 0;
					}
				}
				continue;
			}
			if (block) {
				if (c == '*' && i + 1 < n && sql.charAt(i + 1) == '/') {
					block = false;
					i++;
				}
				continue;
			}
			if (bracket) {
				if (c == ']') {
					if (i + 1 < n && sql.charAt(i + 1) == ']') {
						i++;
					} else {
						bracket = false;
					}
				}
				continue;
			}
			if (c == '\'' || c == '"' || c == '`') {
				quote = c;
				continue;
			}
			if (c == '[') {
				bracket = true;
				continue;
			}
			// 块注释内部的--、行标记等不参与判断(如sqltoy_original_mark_end自身的--)
			if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
				block = true;
				i++;
				continue;
			}
			// 末行出现行注释标记,追加到同一行的内容都会被吞掉
			if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
				return "\n";
			}
		}
		// update 2026-12-09 保守兜底:上面按标准引号语义扫描,遇到方言字面量可能把真实--误判为字面量内容
		// (如mysql 'it\'s' -- tail 在标准语义下引号奇偶错位),此时只要末行含--就补换行;误判只多空白
		String lastLine = sql.substring(start);
		if (lastLine.indexOf("--") >= 0 && hasAmbiguousQuoteSyntax(lastLine)) {
			return "\n";
		}
		return " ";
	}

	/**
	 * @description 判断末行是否含本方法无法精确解析的方言字面量语法:mysql反斜杠转义、PostgreSQL
	 *              dollar-quote($tag$)、Oracle q-quote(q'...'),或单引号总数不成对(转义会造成奇偶错位)。
	 *              这些场景下引号状态不可信,行注释判定须保守。
	 * @param line 末行文本
	 * @return true表示存在方言字面量/引号奇偶异常
	 */
	private static boolean hasAmbiguousQuoteSyntax(String line) {
		int singleQuotes = 0;
		for (int i = 0; i < line.length(); i++) {
			char c = line.charAt(i);
			if (c == '\'') {
				singleQuotes++;
			} else if (c == '\\' || c == '$') {
				// mysql \' 转义、PostgreSQL $tag$ 引用
				return true;
			} else if ((c == 'q' || c == 'Q') && i + 1 < line.length() && line.charAt(i + 1) == '\'') {
				// Oracle q'[...]' 引用
				return true;
			}
		}
		return (singleQuotes & 1) == 1;
	}

	/**
	 * @description 定位"#["动态sql段的结束位置:按"["和"]"成对扫描(与SqlConfigParseUtils.processNullConditions
	 *              定位#[]段所用StringUtil.getSymMarkIndex同口径),段内允许[:ids[i]]这类循环下标写法,
	 *              不能按首个"]"截断
	 * @param sql   原始sql
	 * @param start "["所在下标
	 * @return 配对"]"之后的下标,未配对返回sql长度
	 */
	private static int findPseudoSegmentEnd(String sql, int start) {
		int close = StringUtil.getSymMarkIndex("[", "]", sql, start);
		return close < 0 ? sql.length() : close + 1;
	}

	private static boolean isEscapeStringStart(String sql, int start) {
		char c = sql.charAt(start);
		// LIKE'C:\' 中的 E 属于 LIKE 词元，不能开启 PostgreSQL E 字符串。
		return (c == 'E' || c == 'e') && start + 1 < sql.length() && sql.charAt(start + 1) == '\''
				&& (start == 0 || !Character.isJavaIdentifierPart(sql.codePointBefore(start)));
	}

	/**
	 * @description 从start处的引号开始找闭合位置,支持''、""、``双写转义及[]的]]转义;
	 *              mysql系backslashEscape=true时\'不终结字符串
	 * @return 闭合引号后的下标,未闭合返回-1
	 */
	private static int findQuotedEnd(String sql, int start, char quote, boolean backslashEscape) {
		int i = start + 1;
		int n = sql.length();
		while (i < n) {
			char c = sql.charAt(i);
			if (backslashEscape && c == '\\' && i + 1 < n) {
				i += 2;
				continue;
			}
			if (c == quote) {
				if (i + 1 < n && sql.charAt(i + 1) == quote) {
					i += 2;
					continue;
				}
				return i + 1;
			}
			i++;
		}
		return -1;
	}

	/**
	 * @description 定位PostgreSQL美元引用字符串($tag$...$tag$)闭合位置
	 * @return 闭合分隔符后的下标,非美元引用或未闭合返回-1
	 */
	private static int findDollarQuoteEnd(String sql, int start) {
		int n = sql.length();
		int j = start + 1;
		// tag可为空或由字母/下划线开头,后续字母数字/下划线
		if (j < n && (Character.isLetter(sql.charAt(j)) || sql.charAt(j) == '_')) {
			j++;
			while (j < n && (Character.isLetterOrDigit(sql.charAt(j)) || sql.charAt(j) == '_')) {
				j++;
			}
		}
		if (j >= n || sql.charAt(j) != '$') {
			return -1;
		}
		String delimiter = sql.substring(start, j + 1);
		int close = sql.indexOf(delimiter, j + 1);
		return close < 0 ? -1 : close + delimiter.length();
	}

	/**
	 * @description 定位Oracle
	 *              q-quote(q'[...]'/q'{...}'/q'(...)'/q'&lt;...&gt;'/q'!...!')
	 *              的闭合位置
	 * @return 闭合位置后的下标,非q-quote或未闭合返回-1
	 */
	private static int findQQuoteEnd(String sql, int start) {
		int n = sql.length();
		if (start + 2 >= n) {
			return -1;
		}
		char open = sql.charAt(start + 2);
		char close;
		switch (open) {
		case '[':
			close = ']';
			break;
		case '{':
			close = '}';
			break;
		case '(':
			close = ')';
			break;
		case '<':
			close = '>';
			break;
		default:
			close = open;
			break;
		}
		int end = sql.indexOf(close + "'", start + 3);
		return end < 0 ? -1 : end + 2;
	}

	/**
	 * 获取单条记录
	 * 
	 * @param typeHandler        自定义类型处理器，非null时优先通过其完成列值转换
	 * @param queryStr           查询sql语句
	 * @param params             sql中?对应的参数值数组
	 * @param voClass            目标VO对象类型
	 * @param rowCallbackHandler 行数据处理回调接口，非null时逐行回调处理
	 * @param conn               数据库连接对象
	 * @param profile            数据库类型，参见DataSourceUtils.DBType
	 * @param ignoreAllEmptySet  true表示整行数据全为空值时跳过不构造对象
	 * @param colFieldMap        数据库列名与对象属性的对照映射，null时按列名去除下划线映射
	 * @return 单条记录对应的VO对象，无数据返回null，结果多于一条抛出IllegalAccessException
	 * @throws Exception
	 */
	public static Object loadByJdbcQuery(TypeHandler typeHandler, final String queryStr, final Object[] params,
			final Class voClass, final RowCallbackHandler rowCallbackHandler, final Connection conn,
			final DBProfile profile, final boolean ignoreAllEmptySet, final HashMap<String, String> colFieldMap,
			final Integer queryTimeout) throws Exception {
		List result = findByJdbcQuery(typeHandler, queryStr, params, voClass, rowCallbackHandler, null, conn, profile,
				ignoreAllEmptySet, colFieldMap, -1, -1, queryTimeout);
		if (result != null && !result.isEmpty()) {
			if (result.size() > 1) {
				throw new IllegalAccessException(
						"the query result is not unique, loadByJdbcQuery only supports a single row query!");
			}
			return result.get(0);
		}
		return null;
	}

	/**
	 * 提供独立的获取sequence下一个值的方法
	 * 
	 * @param conn     数据库连接对象
	 * @param sequence sequence名称
	 * @param dbType   数据库类型，参见DataSourceUtils.DBType
	 * @return sequence的下一个值，获取失败抛出DataAccessException
	 * @throws DataAccessException
	 */
	public static Object getSequenceValue(Connection conn, String sequence, Integer dbType) throws DataAccessException {
		String sql = "";
		if (dbType == DBType.POSTGRESQL || dbType == DBType.POSTGRESQL14 || dbType == DBType.KINGBASE
				|| dbType == DBType.H2) {
			sql = "select nextval('" + sequence + "')";
		} else if (dbType == DBType.SQLSERVER) {
			sql = "select NEXT VALUE FOR " + sequence;
		} else if (dbType == DBType.GAUSSDB || dbType == DBType.MOGDB || dbType == DBType.OPENGAUSS
				|| dbType == DBType.VASTBASE || dbType == DBType.OCEANBASE || dbType == DBType.ORACLE
				|| dbType == DBType.ORACLE11 || dbType == DBType.DM || dbType == DBType.STARDB
				|| dbType == DBType.OSCAR) {
			sql = "select " + sequence + ".nextval";
		} else {
			sql = "select NEXTVAL FOR " + sequence;
		}
		PreparedStatement pst = null;
		ResultSet rs = null;
		Object id = null;
		try {
			SqlExecuteStat.showSql("get next sequence value", sql, null);
			pst = conn.prepareStatement(sql);
			// 设置全局statementTimeout，默认为null
			if (SqlToyConstants.defaultStatementTimeout != null && SqlToyConstants.defaultStatementTimeout > 0) {
				pst.setQueryTimeout(SqlToyConstants.defaultStatementTimeout);
			}
			rs = pst.executeQuery();
			while (rs.next()) {
				id = rs.getObject(1);
				break;
			}
		} catch (Exception e) {
			logger.error("getSequenceValue method execution failed", e);
			throw new DataAccessException(
					"failed to get the value of sequence [" + sequence + "]! error message:" + e.getMessage(), e);
		} finally {
			closeQuietly(rs, pst);
		}
		return id;
	}

	/**
	 * sql 查询并返回List集合结果
	 * 
	 * @param typeHandler        自定义类型处理器，非null时优先通过其完成列值转换
	 * @param queryStr           查询sql语句
	 * @param params             sql中?对应的参数值数组
	 * @param voClass            目标VO对象类型，null时按行List数组返回
	 * @param rowCallbackHandler 行数据处理回调接口，非null时逐行回调处理
	 * @param decryptHandler     字段解密处理器，非null时对列值做解密处理
	 * @param conn               数据库连接对象
	 * @param profile            数据库类型，参见DataSourceUtils.DBType
	 * @param ignoreAllEmptySet  true表示整行数据全为空值时跳过
	 * @param colFieldMap        数据库列名与对象属性的对照映射，null时按列名去除下划线映射
	 * @param fetchSize          批量提取行数，小于等于0不设置
	 * @param maxRows            最大提取行数，小于等于0不设置
	 * @return 查询结果List集合，无数据返回空集合
	 * @throws Exception
	 */
	public static List findByJdbcQuery(TypeHandler typeHandler, final String queryStr, final Object[] params,
			final Class voClass, final RowCallbackHandler rowCallbackHandler, final DecryptHandler decryptHandler,
			final Connection conn, DBProfile profile, final boolean ignoreAllEmptySet,
			final HashMap<String, String> colFieldMap, final int fetchSize, final int maxRows,
			final Integer queryTimeout) throws Exception {
		ResultSet rs = null;
		PreparedStatement pst = null;
		Integer dbType = profile.getDbType();
		try {
			// update 2026-12-15 IoTDB JDBC 仅实现 prepareStatement(String),其余重载直接抛
			// "Does not support prepareStatement"
			pst = (dbType == DBType.IOTDB) ? conn.prepareStatement(queryStr)
					: conn.prepareStatement(queryStr, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
			if (fetchSize > 0) {
				pst.setFetchSize(fetchSize);
			}
			if (maxRows > 0) {
				pst.setMaxRows(maxRows);
			}
			if (queryTimeout != null && queryTimeout > 0) {
				pst.setQueryTimeout(queryTimeout);
			}
			// 设置全局statementTimeout，默认为null
			else if (SqlToyConstants.defaultStatementTimeout != null && SqlToyConstants.defaultStatementTimeout > 0) {
				pst.setQueryTimeout(SqlToyConstants.defaultStatementTimeout);
			}
		} catch (Exception e) {
			// update 2026-11-10 setter阶段异常时关闭已创建的statement:
			// 此前创建到收口(preparedStatementProcess的finally)之间有裸露窗口,异常路径依赖连接归还被池淘汰时兜底回收
			closeQuietly(pst);
			throw e;
		}
		List result = (List) preparedStatementProcess(null, pst, rs, new PreparedStatementResultHandler() {
			@Override
			public void execute(Object obj, PreparedStatement pst, ResultSet rs) throws Exception {
				try {
					setParamsValue(typeHandler, conn, profile, pst, params, null, 0);
					rs = pst.executeQuery();
					this.setResult(processResultSet(dbType, typeHandler, rs, voClass, rowCallbackHandler,
							decryptHandler, 0, ignoreAllEmptySet, colFieldMap));
				} catch (Exception e) {
					throw e;
				} finally {
					if (rs != null) {
						rs.close();
						rs = null;
					}
				}
			}
		});
		// 为null返回一个空集合
		if (result == null) {
			result = new ArrayList();
		}
		return result;
	}

	/**
	 * 处理sql查询时的结果集, 当没有反调或voClass反射处理时以数组方式返回resultSet的数据
	 * 
	 * @param typeHandler        自定义类型处理器，非null时优先通过其完成列值转换
	 * @param rs                 ResultSet结果集对象
	 * @param voClass            目标VO对象类型，null时优先走rowCallbackHandler或行数组返回
	 * @param rowCallbackHandler 行数据处理回调接口，非null时逐行回调处理
	 * @param decryptHandler     字段解密处理器，非null时对列值做解密处理
	 * @param startColIndex      起始提取列下标(从0开始，按行数组返回时生效)
	 * @param ignoreAllEmptySet  true表示整行数据全为空值时跳过
	 * @param colFieldMap        数据库列名与对象属性的对照映射，null时按列名去除下划线映射
	 * @return 查询结果集合(VO集合、回调结果或二维List数组)，超出最大提取阀值时中断提取
	 * @throws Exception
	 */
	public static List processResultSet(Integer dbType, TypeHandler typeHandler, ResultSet rs, Class voClass,
			RowCallbackHandler rowCallbackHandler, final DecryptHandler decryptHandler, int startColIndex,
			boolean ignoreAllEmptySet, final HashMap<String, String> colFieldMap) throws Exception {
		// 记录行记数器
		int index = 0;
		// 提取数据预警阈值
		int warnThresholds = SqlToyConstants.getWarnThresholds();
		// 是否超出阈值
		boolean warnLimit = false;
		// 最大阀值
		long maxThresholds = SqlToyConstants.getMaxThresholds();
		boolean maxLimit = false;
		// 最大值要大于等于警告阀值
		if (maxThresholds > 1 && maxThresholds <= warnThresholds) {
			maxThresholds = warnThresholds;
		}
		List result;
		if (voClass != null) {
			result = reflectResultToVO(dbType, typeHandler, decryptHandler, rs, voClass, ignoreAllEmptySet,
					colFieldMap);
		} else if (rowCallbackHandler != null) {
			while (rs.next()) {
				rowCallbackHandler.processRow(rs, index);
				index++;
				// 超出预警阀值
				if (index == warnThresholds) {
					warnLimit = true;
				}
				// 提取数据超过上限(-1表示不限制)
				if (index == maxThresholds) {
					maxLimit = true;
					break;
				}
			}
			result = rowCallbackHandler.getResult();
		} else {
			// 取得字段列数,在没有rowCallbackHandler用数组返回
			int rowCnt = rs.getMetaData().getColumnCount();
			// update 2026-10-10 列读取策略预分类(与reflectResultToVO/ResultUtils.processResultRow
			// 同口径):oracle的JSON/VECTOR列getObject直接抛ORA-17004/18722须TEXT_READ文本化读取,
			// h2 json与mysql系geometry/vector等EXT_BYTE列读回byte[]须按列类型解码;此前裸List
			// 路径遗漏预分类与归一,ext类型列以byte[]/PGobject驱动专属形态静默进入结果行
			String[] columnTypes = ResultUtils.readColumnTypeNames(rs, rowCnt);
			int[] columnKinds = ResultUtils.buildColumnKinds(dbType, columnTypes);
			List items = new ArrayList();
			Object fieldValue = null;
			boolean allNull = true;
			// oracle 的时间戳非标准java类型
			boolean convertOracleTimestamp = SqlToyConstants.convertOracleTimestamp();
			int blobSize;
			while (rs.next()) {
				allNull = true;
				List rowData = new ArrayList();
				for (int i = startColIndex; i < rowCnt; i++) {
					// 处理clob;TEXT_READ列(oracle JSON/VECTOR、db2gse空间列)改文本化读取;
					// 均不可用)按字节读取后UTF-8解码去尾空白,与processResultRow/VO路径三策略同口径
					if (columnKinds[i] == ResultUtils.COLUMN_TEXT_READ) {
						fieldValue = rs.getString(i + 1);
					} else {
						fieldValue = rs.getObject(i + 1);
					}
					if (fieldValue != null) {
						allNull = false;
						if (fieldValue instanceof java.sql.Clob) {
							fieldValue = clobToString((java.sql.Clob) fieldValue);
						} else if (fieldValue instanceof java.sql.Blob) {
							java.sql.Blob blob = (java.sql.Blob) fieldValue;
							blobSize = (int) blob.length();
							if (blobSize > 0) {
								fieldValue = blob.getBytes(1, blobSize);
							} else {
								fieldValue = new byte[0];
							}
						} else {
							if (convertOracleTimestamp
									&& fieldValue.getClass().getTypeName().equals("oracle.sql.TIMESTAMP")) {
								fieldValue = BeanUtil.oracleTimeStampConvert(fieldValue);
							}
							// update 2026-10-10 ext类型归一:pg系json/vector/geometry的PGobject、
							// EXT_BYTE列的byte[]等驱动专属形态归一为文本/原生数组(与Map/VO路径同口径)
							fieldValue = ResultUtils.normalizeExtTypeValue(fieldValue, dbType,
									(columnKinds[i] == ResultUtils.COLUMN_EXT_BYTE) ? columnTypes[i] : null);
						}
						// java 特定类型处理
						if (typeHandler != null) {
							fieldValue = typeHandler.toJavaType(dbType, fieldValue);
						}
					}
					rowData.add(fieldValue);
				}
				if (!(allNull && ignoreAllEmptySet)) {
					items.add(rowData);
				}
				index++;
				// 超出预警阀值
				if (index == warnThresholds) {
					warnLimit = true;
				}
				// 超出最大提取数据阀值,直接终止数据提取
				if (index == maxThresholds) {
					maxLimit = true;
					break;
				}
			}
			result = items;
		}
		// 提醒实际提取数据量
		if (warnLimit) {
			logger.warn("Large Result:total={}>={}", index, warnThresholds);
		}
		// 超过最大提取数据阀值
		if (maxLimit) {
			logger.error("Max Large Result:total={}>={}", index, maxThresholds);
		}
		return result;
	}

	// 仅提供对象形式的批量保存、修改、删除相关的最终sql执行
	public static Long batchUpdateForPOJO(TypeHandler typeHandler, final String updateSql,
			final List<Object[]> rowDatas, final Integer[] fieldsType, final int batchSize, final Boolean autoCommit,
			final Connection conn, final DBProfile profile) throws Exception {
		// update 2026-9-6 原实现与SqlUtil.batchUpdateByJdbc的批量执行骨架(prepare/分批executeBatch/
		// 尾部批次补齐/autoCommit恢复/close)完全同构,属复制演化产物,骨架级改动需双处同步极易漏改;
		// 收敛为薄包装:数组逐位绑定封装为InsertRowCallbackHandler闭包,批量骨架统一由batchUpdateByJdbc承载;
		// 原fieldsDefaultValue/fieldsNullable参数剔除:数据取值阶段(reflectBeansToInnerAry配合
		// getDefaultValues)已完成null单元格的默认值填充,绑定层二次填充属冗余
		return batchUpdateByJdbc(typeHandler, updateSql, rowDatas, batchSize,
				new org.sagacity.sqltoy.callback.InsertRowCallbackHandler() {
					@Override
					public void process(PreparedStatement pst, int rowIndex, Object rowData) throws SQLException {
						Object[] row = (Object[]) rowData;
						int fieldType;
						for (int j = 0, n = row.length; j < n; j++) {
							fieldType = (fieldsType == null) ? -1 : fieldsType[j];
							try {
								SqlUtil.setParamValue(typeHandler, conn, profile, pst, row[j], fieldType, j + 1);
							} catch (java.io.IOException e) {
								// 接口仅声明SQLException,blob等流式写值的IOException包装上抛
								throw new SQLException("batchUpdateForPOJO bind parameter failed!", e);
							}
						}
					}
				}, fieldsType, autoCommit, conn, profile);
	}

	/**
	 * 通过jdbc方式批量插入数据，一般提供给数据采集时或插入临时表使用，一般采用hibernate 方式插入 <br/>
	 * 返回值为影响行数统计:本方法按行执行(每次addBatch绑定一行数据),对Oracle等驱动
	 * executeBatch返回SUCCESS_NO_INFO(-2,语句成功但行数未知)的语句按1行计,
	 * 对单行语句(insert、按主键update/delete)结果精确;若传入一条语句影响多行的sql则为估算值
	 * 
	 * @param typeHandler       自定义类型处理器，非null时优先通过其完成参数设置
	 * @param updateSql         增删改sql语句，?参数与数据行字段一一对应
	 * @param rowDatas          待处理的数据集合，元素可为数组、集合或bean(配合insertCallhandler)
	 * @param batchSize         批处理提交大小
	 * @param insertCallhandler 行数据参数绑定回调接口，null时按数组/集合方式绑定参数
	 * @param updateTypes       各参数对应的java.sql.Types类型数组，null时按参数值自动判断
	 * @param autoCommit        是否自动提交，null时保持连接原有提交方式
	 * @param conn              数据库连接对象
	 * @param profile           数据库类型，参见DataSourceUtils.DBType
	 * @return 实际影响的行数统计
	 * @throws Exception
	 */
	public static Long batchUpdateByJdbc(TypeHandler typeHandler, final String updateSql, final Collection rowDatas,
			final int batchSize, final InsertRowCallbackHandler insertCallhandler, final Integer[] updateTypes,
			final Boolean autoCommit, final Connection conn, final DBProfile profile) throws Exception {
		if (rowDatas == null || rowDatas.isEmpty()) {
			// update 2026-9-6 空数据返回0属正常业务场景(如saveAll空集合),由error降为warn
			logger.warn("batchUpdateByJdbc: the data is empty, sql={}", updateSql);
			return 0L;
		}
		// update 2026-9-14 防御外部传入batchSize<1(saveOrUpdateAll/saveAllIgnoreExist公开API
		// 直通用户值):0会触发meter%batchSize除零,负数使addBatch永不整批执行
		int realBatchSize = Math.max(1, batchSize);
		// sql中?参数数量
		int argsCnt = StringUtil.matchCnt(SqlConfigParseUtils.clearDblQuestMark(updateSql),
				SqlConfigParseUtils.ARG_REGEX);
		PreparedStatement pst = null;
		long updateCount = 0;
		// 提升到try外:finally中的autoCommit恢复需要读取
		boolean hasSetAutoCommit = false;
		try {
			boolean useCallHandler = true;
			// 是否使用反调方式
			if (insertCallhandler == null) {
				useCallHandler = false;
			}
			// 是否自动提交
			if (autoCommit != null && autoCommit.booleanValue() != conn.getAutoCommit()) {
				conn.setAutoCommit(autoCommit.booleanValue());
				hasSetAutoCommit = true;
			}
			pst = conn.prepareStatement(updateSql);
			// 设置全局statementTimeout，默认为null
			if (SqlToyConstants.defaultStatementTimeout != null && SqlToyConstants.defaultStatementTimeout > 0) {
				pst.setQueryTimeout(SqlToyConstants.defaultStatementTimeout);
			}
			int totalRows = rowDatas.size();
			boolean useBatch = (totalRows > 1) ? true : false;
			Object rowData;
			int index = 0;
			// 批处理计数器
			int meter = 0;
			int paramCnt;
			for (Iterator iter = rowDatas.iterator(); iter.hasNext();) {
				rowData = iter.next();
				index++;
				if (rowData != null) {
					// 使用反调
					if (useCallHandler) {
						insertCallhandler.process(pst, index, rowData);
					} else {
						// 使用对象properties方式传值
						if (rowData.getClass().isArray()) {
							Object[] tmp = CollectionUtil.convertArray(rowData);
							paramCnt = tmp.length;
							// 第一次做长度校验
							if (meter == 0 && argsCnt != paramCnt) {
								throw new IllegalArgumentException("the ? param count [" + argsCnt
										+ "] in the batchUpdate sql does not equal the actual param count [" + paramCnt
										+ "], please check!");
							}
							for (int i = 0; i < paramCnt; i++) {
								setParamValue(typeHandler, conn, profile, pst, tmp[i],
										updateTypes == null ? -1 : updateTypes[i], i + 1);
							}
						} else if (rowData instanceof Collection) {
							Collection tmp = (Collection) rowData;
							paramCnt = tmp.size();
							// 第一次做长度校验
							if (meter == 0 && argsCnt != paramCnt) {
								throw new IllegalArgumentException("the ? param count [" + argsCnt
										+ "] in the batchUpdate sql does not equal the actual param count [" + paramCnt
										+ "], please check!");
							}
							int tmpIndex = 0;
							for (Iterator tmpIter = tmp.iterator(); tmpIter.hasNext();) {
								setParamValue(typeHandler, conn, profile, pst, tmpIter.next(),
										updateTypes == null ? -1 : updateTypes[tmpIndex], tmpIndex + 1);
								tmpIndex++;
							}
						}
					}
					meter++;
					// 批量执行
					if (useBatch) {
						pst.addBatch();
						if ((meter % realBatchSize) == 0) {
							int[] updateRows = pst.executeBatch();
							updateCount = updateCount + sumBatchUpdateCounts(updateRows, profile);
							pst.clearBatch();
						}
					} // 单条执行
					else {
						int update = pst.executeUpdate();
						// update 2026-12-15 IoTDB JDBC executeUpdate 成功时恒返回0(不回传影响行数),
						// 单行批量入口(saveAll 只1条时走此路径)按1行计
						updateCount = (profile != null && profile.getDbType() == DBType.IOTDB && update == 0) ? 1
								: update;
					}
				}
			}
			// 集合尾部为null的行不会进入循环体内的批次执行判断，未执行的尾部批次需在循环外补齐执行
			if (useBatch && (meter % realBatchSize) != 0) {
				int[] updateRows = pst.executeBatch();
				updateCount = updateCount + sumBatchUpdateCounts(updateRows, profile);
				pst.clearBatch();
			}
		} catch (Exception e) {
			// update 2026-9-14 与executeBatchSql同步:已切换为手动提交的场景失败必须回滚——否则finally中
			// 恢复autoCommit(true)按JDBC规范会提交当前事务,已执行的批次被静默部分提交(调用方收到异常
			// 却已有数据落库);autoCommit=true分支无需回滚,其批次在执行时即已提交
			if (hasSetAutoCommit && !autoCommit.booleanValue()) {
				rollbackQuietly(conn);
			}
			logger.error(e.getMessage(), e);
			throw e;
		} finally {
			// update 2026-9-14 autoCommit恢复移入finally:原仅在成功路径恢复,异常时连接带着
			// 被改写的提交方式归还池化连接(池复位不保证)
			if (hasSetAutoCommit) {
				try {
					conn.setAutoCommit(!autoCommit);
				} catch (SQLException se) {
					logger.error(se.getMessage(), se);
				}
			}
			closeQuietly(pst);
		}
		return updateCount;
	}

	/**
	 * 统计批量执行影响行数
	 * 
	 * @description 框架批量链路均为按行执行(每次addBatch绑定一行数据):
	 *              SUCCESS_NO_INFO(-2)表示语句执行成功但驱动不提供行数(如Oracle批量、 MySQL
	 *              rewriteBatchedStatements),按1计才能得到真实行数; EXECUTE_FAILED(-3)按0计
	 * @param updateRows executeBatch返回的各语句影响行数数组
	 * @return 累加后的总影响行数，SUCCESS_NO_INFO(-2)按1计，EXECUTE_FAILED(-3)按0计
	 */
	static long sumBatchUpdateCounts(int[] updateRows) {
		long total = 0;
		for (int t : updateRows) {
			if (t > 0) {
				total += t;
			} else if (t == java.sql.Statement.SUCCESS_NO_INFO) {
				total += 1;
			}
		}
		return total;
	}

	/**
	 * update 2026-12-15 统计批量执行影响行数(IoTDB 专用口径):
	 * IoTDB JDBC executeBatch 返回的是 TSStatusCode(成功为 200,重定向建议为其它正数)而非
	 * 每条语句影响行数,框架每次 addBatch 绑定一行,成功时数组长度即批内行数;若不纠正会
	 * 把 200 当行数累计(saveAll 返回 200*行数)
	 *
	 * @param updateRows executeBatch 返回数组
	 * @param profile    连接档案
	 * @return 影响行数
	 */
	static long sumBatchUpdateCounts(int[] updateRows, DBProfile profile) {
		if (profile != null && profile.getDbType() == DBType.IOTDB) {
			return updateRows.length;
		}
		return sumBatchUpdateCounts(updateRows);
	}

	/**
	 * 计算树形结构表中的:节点层级、节点对应所有上级节点的路径、是否叶子节点
	 * 
	 * @param typeHandler    自定义类型处理器，非null时优先通过其完成参数设置
	 * @param treeTableModel 树形表模型(表名、id/pid字段、层级字段、路径字段、叶子字段等)
	 * @param conn           数据库连接对象
	 * @param profile        数据库类型，参见DataSourceUtils.DBType
	 * @return 处理成功返回true，模型必填字段缺失抛出IllegalArgumentException
	 * @throws Exception
	 */
	public static boolean wrapTreeTableRoute(TypeHandler typeHandler, final TreeTableModel treeTableModel,
			Connection conn, final DBProfile profile, final Integer queryTimeout) throws Exception {
		return wrapTreeTableRoute(typeHandler, treeTableModel, conn, profile, queryTimeout, null);
	}

	/**
	 * 构造树形表的节点路径、节点层级、节点类别(是否叶子节点)
	 * 
	 * @param typeHandler       自定义类型处理器，非null时优先通过其完成参数设置
	 * @param treeTableModel    树形表模型(表名、id/pid字段、层级字段、路径字段、叶子字段等)
	 * @param conn              数据库连接对象
	 * @param profile           数据库类型，参见DataSourceUtils.DBType
	 * @param queryTimeout      查询超时时间(秒)，null时使用默认值
	 * @param unifyUpdateFields 公共更新字段(数据库列名->值,如最后修改人、最后修改时间),
	 *                          非null时附加到全部路由update语句的set子句并绑定参数
	 * @return 处理成功返回true，模型必填字段缺失抛出IllegalArgumentException
	 * @throws Exception
	 */
	public static boolean wrapTreeTableRoute(TypeHandler typeHandler, final TreeTableModel treeTableModel,
			Connection conn, final DBProfile profile, final Integer queryTimeout,
			final Map<String, Object> unifyUpdateFields) throws Exception {
		if (StringUtil.isBlank(treeTableModel.getTableName()) || StringUtil.isBlank(treeTableModel.getIdField())
				|| StringUtil.isBlank(treeTableModel.getPidField())
				|| StringUtil.isBlank(treeTableModel.getPidValue())) {
			logger.error("please set the table name, id field name, pid field name and pidValue of the tree table!");
			throw new IllegalArgumentException("tableName, idField, pidField and pidValue must all be provided!");
		}
		Integer dbType = profile.getDbType();
		// 公共更新字段转数组,便于sql拼接与参数绑定
		String[] unifyColumns = null;
		Object[] unifyValues = null;
		if (unifyUpdateFields != null && !unifyUpdateFields.isEmpty()) {
			unifyColumns = new String[unifyUpdateFields.size()];
			unifyValues = new Object[unifyUpdateFields.size()];
			int unifyIndex = 0;
			for (Map.Entry<String, Object> entry : unifyUpdateFields.entrySet()) {
				unifyColumns[unifyIndex] = ReservedWordsUtil.convertWord(entry.getKey(), dbType);
				unifyValues[unifyIndex] = entry.getValue();
				unifyIndex++;
			}
		}
		String flag = "";
		// 判断是否字符串类型
		if (treeTableModel.isChar()) {
			flag = "'";
		}
		String nodeRouteField = ReservedWordsUtil.convertWord(treeTableModel.getNodeRouteField(), dbType);
		String nodeLevelField = ReservedWordsUtil.convertWord(treeTableModel.getNodeLevelField(), dbType);
		String idField = ReservedWordsUtil.convertWord(treeTableModel.getIdField(), dbType);
		String pidField = ReservedWordsUtil.convertWord(treeTableModel.getPidField(), dbType);
		String tableName = ReservedWordsUtil.convertSimpleSql(treeTableModel.getTableName(), dbType);
		String conditions = ReservedWordsUtil.convertWord(treeTableModel.getConditions(), dbType);
		String leafField = ReservedWordsUtil.convertWord(treeTableModel.getLeafField(), dbType);
		// 修改nodeRoute和nodeLevel
		if (StringUtil.isNotBlank(nodeRouteField) && StringUtil.isNotBlank(nodeLevelField)) {
			StringBuilder nextNodeQueryStr = new StringBuilder("select ").append(idField).append(",")
					.append(nodeRouteField).append(",").append(pidField).append(" from ").append(tableName)
					.append(" where ").append(pidField).append(" in (${inStr})");
			String idInfoSql = "select ".concat(nodeLevelField).concat(",").concat(nodeRouteField).concat(" from ")
					.concat(tableName).concat(" where ").concat(idField).concat("=").concat(flag)
					.concat(treeTableModel.getPidValue().toString()).concat(flag);
			// 附加条件(如一张表里面分账套,将多家企业的部门信息放于一张表中,附加条件就可以是账套)
			if (StringUtil.isNotBlank(conditions)) {
				idInfoSql = idInfoSql.concat(" and ").concat(conditions);
			}
			// 获取层次等级
			List idInfo = findByJdbcQuery(typeHandler, idInfoSql, null, null, null, null, conn, profile, false, null,
					SqlToyConstants.FETCH_SIZE, -1, queryTimeout);
			// 设置第一层level
			int nodeLevel = 0;
			String nodeRoute = "";
			if (idInfo != null && !idInfo.isEmpty()) {
				if (((List) idInfo.get(0)).get(0) == null) {
					throw new DataAccessException("the node level field [" + nodeLevelField + "] of the row with id ["
							+ treeTableModel.getPidValue()
							+ "] is null, do not call wrapTreeTableRoute across levels!");
				}
				if (((List) idInfo.get(0)).get(1) == null) {
					throw new DataAccessException("the node route field [" + nodeRouteField + "] of the row with id ["
							+ treeTableModel.getPidValue()
							+ "] is null, do not call wrapTreeTableRoute across levels!");
				}
				nodeLevel = Integer.parseInt(((List) idInfo.get(0)).get(0).toString());
				nodeRoute = ((List) idInfo.get(0)).get(1).toString();
			}
			StringBuilder updateLevelAndRoute = new StringBuilder("update ").append(tableName).append(" set ")
					.append(nodeLevelField).append("=?,").append(nodeRouteField).append("=? ");
			// 附加公共更新字段(如最后修改人、最后修改时间)
			if (unifyColumns != null) {
				for (String unifyColumn : unifyColumns) {
					updateLevelAndRoute.append(",").append(unifyColumn).append("=?");
				}
			}
			updateLevelAndRoute.append(" where ").append(idField).append("=?");
			// 附加条件
			if (StringUtil.isNotBlank(conditions)) {
				nextNodeQueryStr.append(" and ").append(conditions);
				updateLevelAndRoute.append(" and ").append(conditions);
			}
			// 模拟指定节点的信息
			HashMap pidsMap = new HashMap();
			pidsMap.put(treeTableModel.getPidValue().toString(), nodeRoute);
			// 下级节点
			List ids;
			if (StringUtil.isNotBlank(treeTableModel.getIdValue())) {
				StringBuilder firstNextNodeQuery = new StringBuilder("select ").append(idField).append(",")
						.append(nodeRouteField).append(",").append(pidField).append(" from ").append(tableName)
						.append(" where ").append(idField).append("=?");
				if (StringUtil.isNotBlank(conditions)) {
					firstNextNodeQuery.append(" and ").append(conditions);
				}
				ids = findByJdbcQuery(typeHandler, firstNextNodeQuery.toString(),
						new Object[] { treeTableModel.getIdValue() }, null, null, null, conn, profile, false, null,
						SqlToyConstants.FETCH_SIZE, -1, queryTimeout);
			} else {
				ids = findByJdbcQuery(typeHandler,
						nextNodeQueryStr.toString().replaceFirst("\\$\\{inStr\\}",
								flag + treeTableModel.getPidValue() + flag),
						null, null, null, null, conn, profile, false, null, SqlToyConstants.FETCH_SIZE, -1,
						queryTimeout);
			}
			if (ids != null && !ids.isEmpty()) {
				processNextLevel(typeHandler, updateLevelAndRoute.toString(), nextNodeQueryStr.toString(),
						treeTableModel, pidsMap, ids, nodeLevel + 1, conn, profile, queryTimeout, unifyValues);
			}
		}
		// 设置节点是否为叶子节点，（mysql不支持update table where in 机制）
		if (StringUtil.isNotBlank(leafField)) {
			// 将所有记录先全部设置为叶子节点(isLeaf=1)
			StringBuilder updateLeafSql = new StringBuilder();
			updateLeafSql.append("update ").append(tableName);
			updateLeafSql.append(" set ").append(leafField).append("=1");
			// 附加公共更新字段(如最后修改人、最后修改时间)
			if (unifyColumns != null) {
				for (String unifyColumn : unifyColumns) {
					updateLeafSql.append(",").append(unifyColumn).append("=?");
				}
			}
			// 附加条件(保留)
			if (StringUtil.isNotBlank(conditions)) {
				updateLeafSql.append(" where ").append(conditions);
			}
			// 先将所有节点设置为叶子
			executeSql(typeHandler, updateLeafSql.toString(), unifyValues, null, conn, profile, null, true);
			// 再设置父节点的记录为非叶子节点(isLeaf=0)
			StringBuilder updateTrunkLeafSql = new StringBuilder();
			updateTrunkLeafSql.append("update ").append(tableName);
			// update 2018-5-11 支持mysql8
			if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.DORIS
					|| dbType == DBType.STARROCKS) {
				// update sys_organ_info a inner join (select t.organ_pid from
				// sys_organ_info t) b
				// on a.organ_id=b.organ_pid set IS_LEAF=0
				// set field=value
				updateTrunkLeafSql.append(" inner join (select ");
				updateTrunkLeafSql.append(pidField);
				updateTrunkLeafSql.append(" from ").append(tableName);
				if (StringUtil.isNotBlank(conditions)) {
					updateTrunkLeafSql.append(" where ").append(conditions);
				}
				updateTrunkLeafSql.append(") as t_wrapLeaf ");
				updateTrunkLeafSql.append(" on ");
				updateTrunkLeafSql.append(idField).append("=t_wrapLeaf.").append(pidField);
				updateTrunkLeafSql.append(" set ");
				updateTrunkLeafSql.append(leafField).append("=0");
				if (unifyColumns != null) {
					for (String unifyColumn : unifyColumns) {
						updateTrunkLeafSql.append(",").append(unifyColumn).append("=?");
					}
				}
				if (StringUtil.isNotBlank(conditions)) {
					updateTrunkLeafSql.append(" where ").append(conditions);
				}
			} else {
				// update organ_info set IS_LEAF=0
				// where organ_id in (select organ_pid from organ_info)
				updateTrunkLeafSql.append(" set ");
				updateTrunkLeafSql.append(leafField).append("=0");
				if (unifyColumns != null) {
					for (String unifyColumn : unifyColumns) {
						updateTrunkLeafSql.append(",").append(unifyColumn).append("=?");
					}
				}
				updateTrunkLeafSql.append(" where ").append(idField);
				updateTrunkLeafSql.append(" in (select ").append(pidField);
				updateTrunkLeafSql.append(" from ").append(tableName);
				if (StringUtil.isNotBlank(conditions)) {
					updateTrunkLeafSql.append(" where ").append(conditions);
				}
				updateTrunkLeafSql.append(") ");
				if (StringUtil.isNotBlank(conditions)) {
					updateTrunkLeafSql.append(" and ").append(conditions);
				}
			}
			executeSql(typeHandler, updateTrunkLeafSql.toString(), unifyValues, null, conn, profile, null, false);
		}
		return true;
	}

	/**
	 * TreeTableRoute中处理下一层级的递归方法，逐层计算下一级节点的节点层次和路径
	 * 
	 * @param typeHandler         自定义类型处理器，非null时优先通过其完成参数设置
	 * @param updateLevelAndRoute 更新节点层级和路径的sql语句
	 * @param nextNodeQueryStr    查询下一层级节点的sql语句(含${inStr}占位)
	 * @param treeTableModel      树形表模型
	 * @param pidsMap             父节点id与父节点路径的映射
	 * @param ids                 下一层级待处理的节点数据(id、路径、pid)
	 * @param nodeLevel           当前处理的节点层级
	 * @param conn                数据库连接对象
	 * @param profile             数据库类型，参见DataSourceUtils.DBType
	 * @param queryTimeout        查询超时时间(秒)
	 * @param unifyValues         公共更新字段对应的参数值数组，null时不绑定
	 * @throws Exception
	 */
	private static void processNextLevel(TypeHandler typeHandler, final String updateLevelAndRoute,
			final String nextNodeQueryStr, final TreeTableModel treeTableModel, final HashMap pidsMap, List ids,
			final int nodeLevel, Connection conn, final DBProfile profile, final Integer queryTimeout,
			final Object[] unifyValues) throws Exception {
		// 修改节点level和节点路径
		batchUpdateByJdbc(typeHandler, updateLevelAndRoute, ids, 500, new InsertRowCallbackHandler() {
			@Override
			public void process(PreparedStatement pst, int index, Object rowData) throws SQLException {
				String id = ((List) rowData).get(0).toString();
				// 获得父节点id和父节点路径
				String pid = ((List) rowData).get(2).toString();
				String nodeRoute = (String) pidsMap.get(pid);
				int size = treeTableModel.getIdLength();
				if (nodeRoute == null || "".equals(nodeRoute.trim())) {
					nodeRoute = "";
					if (!treeTableModel.isChar() || treeTableModel.isAppendZero()) {
						// 负数
						if (NumberUtil.isInteger(pid) && pid.indexOf("-") == 0) {
							nodeRoute = nodeRoute.concat("-")
									.concat(StringUtil.addLeftZero2Len(pid.substring(1), size - 1));
						} else {
							nodeRoute = nodeRoute.concat(StringUtil.addLeftZero2Len(pid, size));
						}
					} else {
						nodeRoute = nodeRoute.concat(StringUtil.addRightBlank2Len(pid, size));
					}
				} else {
					nodeRoute = nodeRoute.trim();
				}
				// update 2018-1-9 增加判断是否以逗号结尾,解决修改过程中出现双逗号问题
				if (!nodeRoute.endsWith(treeTableModel.getSplitSign())) {
					nodeRoute = nodeRoute.concat(treeTableModel.getSplitSign());
				}
				// 回置节点的nodeRoute值
				if (!treeTableModel.isChar() || treeTableModel.isAppendZero()) {
					nodeRoute = nodeRoute.concat(StringUtil.addLeftZero2Len(id, size));
				} else {
					nodeRoute = nodeRoute.concat(StringUtil.addRightBlank2Len(id, size));
				}
				((List) rowData).set(1, nodeRoute);
				// 节点等级
				pst.setInt(1, nodeLevel);
				// 节点路径(当节点路径长度不做补充统一长度操作,则末尾自动加上一个分割符)
				pst.setString(2, nodeRoute + ((size < 2) ? treeTableModel.getSplitSign() : ""));
				// 公共更新字段参数(位置在level、route之后)
				int unifySize = (unifyValues == null) ? 0 : unifyValues.length;
				if (unifyValues != null) {
					for (int i = 0; i < unifySize; i++) {
						pst.setObject(3 + i, unifyValues[i]);
					}
				}
				// id参数位置在公共更新字段之后
				if (treeTableModel.isChar()) {
					pst.setString(3 + unifySize, id);
				} else {
					pst.setLong(3 + unifySize, Long.parseLong(id));
				}
			}
		}, null, null, conn, profile);
		// 处理节点的下一层次
		int size = ids.size();
		int fromIndex = 0;
		int toIndex = -1;
		// 避免in()中的参数过多，每次500个
		String inStrs;
		List subIds = null;
		List nextIds = null;
		boolean exist = false;
		while (toIndex < size) {
			fromIndex = toIndex + 1;
			toIndex += 500;
			if (toIndex >= size - 1) {
				toIndex = size - 1;
				exist = true;
			}
			if (fromIndex >= toIndex) {
				subIds = new ArrayList();
				subIds.add(ids.get(toIndex));
			} else {
				subIds = ids.subList(fromIndex, toIndex + 1);
			}
			inStrs = combineQueryInStr(subIds, 0, null, treeTableModel.isChar());
			// 获取下一层节点
			nextIds = findByJdbcQuery(typeHandler, nextNodeQueryStr.replaceFirst("\\$\\{inStr\\}", inStrs), null, null,
					null, null, conn, profile, false, null, SqlToyConstants.FETCH_SIZE, -1, queryTimeout);
			// 递归处理下一层
			if (nextIds != null && !nextIds.isEmpty()) {
				processNextLevel(typeHandler, updateLevelAndRoute, nextNodeQueryStr, treeTableModel,
						CollectionUtil.hashList(subIds, 0, 1, true), nextIds, nodeLevel + 1, conn, profile,
						queryTimeout, unifyValues);
			}
			if (exist) {
				break;
			}
		}
	}

	/**
	 * sql文件自动创建到数据库
	 * 
	 * @param conn       数据库连接对象
	 * @param sqlContent sql文件内容，支持以分隔符号分割的多条语句
	 * @param batchSize  批处理提交大小，null或小于等于1时默认为100
	 * @param autoCommit 是否自动提交，null时保持连接原有提交方式，执行完毕后恢复
	 * @throws Exception
	 */
	public static void executeBatchSql(Connection conn, String sqlContent, Integer batchSize, Boolean autoCommit)
			throws Exception {
		// 方言识别失败(如无元数据的代理连接)按未识别处理:分割符退化为分号,注释清理按标准SQL口径
		int dbType = DBType.UNDEFINE;
		try {
			dbType = DataSourceUtils.getDBType(conn);
		} catch (Exception e) {
			logger.error("executeBatchSql failed to get the database type!", e);
		}
		String splitSign = DataSourceUtils.getDatabaseSqlSplitSign(dbType);
		// 字面量反斜杠转义口径与主sql解析同分层(全局开关 > 连接档案 > 方言):mysql系的\'不再终结字符串
		boolean backslashEscape = SqlConfigParseUtils.isBackslashEscapeDialect(dbType);
		// 剔除sql中的注释,同时按方言识别#注释、嵌套块注释、方括号标识符;清注释与压缩空白须同口径
		sqlContent = SqlUtil.clearMark(sqlContent, backslashEscape, dbType);
		if (DataSourceUtils.SQLSERVER_SPLIT_SIGN.equals(splitSign)) {
			sqlContent = clearMistyChars(sqlContent, BLANK, backslashEscape);
		}
		// 分割成多个子语句
		String[] statments = StringUtil.splitExcludeSymMark(sqlContent, splitSign, sqlCommentfilters);
		boolean hasSetAutoCommit = false;
		// 是否自动提交
		if (autoCommit != null && autoCommit.booleanValue() != conn.getAutoCommit()) {
			conn.setAutoCommit(autoCommit.booleanValue());
			hasSetAutoCommit = true;
		}
		Statement stat = null;
		try {
			stat = conn.createStatement();
			// 设置全局statementTimeout，默认为null
			if (SqlToyConstants.defaultStatementTimeout != null && SqlToyConstants.defaultStatementTimeout > 0) {
				stat.setQueryTimeout(SqlToyConstants.defaultStatementTimeout);
			}
			int meter = 0;
			// int realBatch = (batchSize == null || batchSize.intValue() > 1) ?
			// batchSize.intValue() : 100;
			int realBatch = (batchSize == null || batchSize.intValue() <= 1) ? 100 : batchSize.intValue();
			int totalRows = statments.length;
			int i = 0;
			for (String sql : statments) {
				if (StringUtil.isNotBlank(sql)) {
					meter++;
					logger.debug("the sql being batch executed:{}", sql);
					stat.addBatch(sql);
				}
				if (meter > 0 && ((meter % realBatch) == 0 || i + 1 == totalRows)) {
					stat.executeBatch();
					stat.clearBatch();
				}
				i++;
			}
		} catch (SQLException e) {
			// 已切换为手动提交的场景失败必须回滚,避免悬挂事务被后续连接复用者意外提交
			if (hasSetAutoCommit && !autoCommit.booleanValue()) {
				rollbackQuietly(conn);
			}
			throw e;
		} finally {
			closeQuietly(stat);
			// 恢复conn原始autoCommit默认值
			if (hasSetAutoCommit) {
				try {
					conn.setAutoCommit(!autoCommit);
				} catch (SQLException se) {
					logger.error("executeBatchSql failed to restore autoCommit!", se);
				}
			}
		}
	}

	/**
	 * 判断sql语句中是否有order by排序
	 * 
	 * @param sql         sql语句
	 * @param judgeUpcase true时检查ORder大写标记(代表分页时是否外层包裹)，存在则视为无order by
	 * @return 最外层存在order by返回true，否则返回false
	 */
	public static boolean hasOrderBy(String sql, boolean judgeUpcase) {
		// 字面量掩码串与原串等长:order by与收括号定位在掩码串上进行,
		// 规避字面量内的)/order by被误判为最外层排序
		String maskedSql = SqlConfigParseUtils.maskLiterals(sql, false);
		// 最后的收括号位置
		int lastBracketIndex = maskedSql.lastIndexOf(")");
		int orderByIndex = StringUtil.matchLastIndex(maskedSql, ORDER_BY_PATTERN, 1);
		// 存在order by
		boolean result = orderByIndex > lastBracketIndex;
		if (!result && orderByIndex >= 0) {
			// update 2026-11-13 修复order by nvl(a,0)/(case when ...)等排序表达式自带收括号的场景:
			// 原判定要求order by位于全串最后一个)之后,表达式内的收括号会把最外层排序误判为无排序。
			// 原判定为false时遍历所有order by候选做相对深度复核:从关键字向后扫描,若出现使
			// 深度低于关键字所在层的")",说明该order by处于某个括号内(子查询/over(...)),否则
			// 说明收括号属于排序表达式自身,判为最外层true。
			// 遍历全部候选是因为最后一个候选可能位于排序表达式内的窗口函数/标量子查询中
			// (如order by a, row_number() over (order by b)),此时更靠前的候选才是最外层排序。
			// 该分支只把false纠正为true,不会把旧true改成false,保持原判定口径不变。
			Matcher matcher = ORDER_BY_PATTERN.matcher(maskedSql);
			int searchStart = 0;
			while (matcher.find(searchStart)) {
				if (isTopLevelOrderBy(maskedSql, matcher.start())) {
					result = true;
					break;
				}
				searchStart = Math.max(matcher.end() - 1, matcher.start() + 1);
			}
		}
		// 特殊处理 order by，通过ORder这种非常规写法代表分页时是否进行外层包裹(建议废弃使用)
		if (judgeUpcase) {
			int upcaseOrderBy = StringUtil.matchLastIndex(maskedSql, UPCASE_ORDER_PATTERN, 1);
			// 原判定(标记位于最后一个)之后)保持不变;新增顶层复核,避免ORder by nvl(...)这类
			// 标记位于排序表达式括号之前时因主判定修复而失效(标记语义始终是强制不包裹)
			if (upcaseOrderBy > lastBracketIndex
					|| (upcaseOrderBy >= 0 && isTopLevelOrderBy(maskedSql, upcaseOrderBy))) {
				result = false;
			}
		}
		return result;
	}

	/**
	 * 判断order by关键字是否处于sql最外层(而非子查询/over(...)等括号内)。
	 * 以关键字所在层的深度为基准向后扫描,一旦出现使深度低于该基准的")",说明关键字被某个
	 * 外层括号闭合,不属于最外层;排序表达式自身的括号先开后闭,不会降低基准深度。
	 * 调用方保证matchIndex为ORDER_BY_PATTERN/UPCASE_ORDER_PATTERN的匹配起点(模式以单个\W开头,
	 * 故关键字首字符位于matchIndex+1)。
	 *
	 * @param maskedSql  已完成字面量掩码的sql,与原串等长
	 * @param matchIndex order by/ORder匹配的起始下标(即关键字前一个非单词字符)
	 * @return true表示该order by不属于任何未闭合的括号层,处于最外层
	 */
	private static boolean isTopLevelOrderBy(String maskedSql, int matchIndex) {
		int keywordIndex = matchIndex + 1;
		if (keywordIndex < 0 || keywordIndex >= maskedSql.length()) {
			return false;
		}
		int depth = 0;
		for (int i = 0; i < keywordIndex; i++) {
			char c = maskedSql.charAt(i);
			if (c == '(') {
				depth++;
			} else if (c == ')') {
				depth--;
			}
		}
		int keywordDepth = depth;
		for (int i = keywordIndex, n = maskedSql.length(); i < n; i++) {
			char c = maskedSql.charAt(i);
			if (c == '(') {
				depth++;
			} else if (c == ')') {
				depth--;
				if (depth < keywordDepth) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * clob转换成字符串
	 *
	 * @param clob java.sql.Clob对象，null返回null
	 * @return clob对应的字符串内容，读取失败返回null
	 */
	public static String clobToString(Clob clob) {
		if (clob == null) {
			return null;
		}
		// 8K
		StringBuilder sb = new StringBuilder(1024 * 8);
		char[] buf = new char[1024];
		int len;
		try (Reader r = clob.getCharacterStream()) {
			while ((len = r.read(buf)) != -1) {
				sb.append(buf, 0, len);
			}
		} catch (Exception e) {
			logger.error("failed to read the Clob: {}", e.getMessage(), e);
			return null;
		}
		return sb.toString();
	}

	/**
	 * update 2026-9-10 truncate语句的方言适配:db2的TRUNCATE TABLE必须携带IMMEDIATE关键字 (裸形态报-104
	 * END-OF-STATEMENT,12.1.2/12.1.5双版本实测);sqlite无TRUNCATE语法, 改写为delete
	 * from等价语义(全表删除)。仅处理truncate前缀语句,其余语句原样返回(前缀
	 * 判断,常规语句零开销);覆盖lightDao.truncate/TableApi.truncate/用户executeSql全部入口
	 *
	 * @param sql    待执行语句
	 * @param dbType 数据库类型
	 * @return 适配目标库的truncate形态
	 */
	static String adaptTruncateSql(String sql, Integer dbType) {
		if (sql == null || dbType == null) {
			return sql;
		}
		String trimmed = sql.trim();
		if (!trimmed.toLowerCase(Locale.ROOT).startsWith("truncate")) {
			return sql;
		}
		if (dbType.intValue() == DBType.DB2 && !trimmed.toLowerCase(Locale.ROOT).endsWith("immediate")) {
			return trimmed.concat(" immediate");
		}
		if (dbType.intValue() == DBType.SQLITE) {
			return trimmed.replaceFirst("(?i)^truncate\\s+table\\s+", "delete from ");
		}
		return sql;
	}

	/**
	 * 执行Sql语句完成修改操作
	 *
	 * @param typeHandler 自定义类型处理器，非null时优先通过其完成参数设置
	 * @param executeSql  增删改sql语句
	 * @param params      sql中?对应的参数值数组
	 * @param paramsType  参数对应的java.sql.Types类型数组，null时按参数值自动判断类型
	 * @param conn        数据库连接对象
	 * @param profile     数据库类型，参见DataSourceUtils.DBType
	 * @param autoCommit  是否自动提交，null时保持连接原有提交方式，执行完毕后恢复
	 * @param processWord true对sql中的关键词做保留字转义处理
	 * @return 实际影响的记录行数
	 * @throws Exception
	 */
	public static Long executeSql(TypeHandler typeHandler, final String executeSql, final Object[] params,
			final Integer[] paramsType, final Connection conn, final DBProfile profile, final Boolean autoCommit,
			boolean processWord) throws Exception {
		int dbType = profile.getDbType();
		// 对sql进行关键词符号替换
		String realSql = processWord ? ReservedWordsUtil.convertSql(executeSql, dbType) : executeSql;
		// update 2026-9-10 truncate语句方言适配(db2须IMMEDIATE/sqlite无truncate语法)
		realSql = adaptTruncateSql(realSql, dbType);
		SqlExecuteStat.showSql("execute sql=", realSql, params);
		// IoTDB JDBC executeUpdate 成功恒返回0(不回传影响行数)。仅 INSERT 路径按1行兜底
		// (单行插入的成功近似,与save/saveAll口径一致);UPDATE/DELETE/DDL 保留驱动原值,
		// 避免0行匹配的更新/删除及DDL被虚报为1行,误导调用方按返回值判断是否命中。
		final boolean iotdbInsertFallback = dbType == DBType.IOTDB
				&& StringUtil.matches(realSql.trim(), "(?i)^insert\\s+into\\W");
		boolean hasSetAutoCommit = false;
		Long updateCounts = null;
		if (autoCommit != null) {
			if (!autoCommit == conn.getAutoCommit()) {
				conn.setAutoCommit(autoCommit);
				hasSetAutoCommit = true;
			}
		}
		try {
			PreparedStatement pst = conn.prepareStatement(realSql);
			// 设置全局statementTimeout，默认为null
			if (SqlToyConstants.defaultStatementTimeout != null && SqlToyConstants.defaultStatementTimeout > 0) {
				pst.setQueryTimeout(SqlToyConstants.defaultStatementTimeout);
			}
			Object result = preparedStatementProcess(null, pst, null, new PreparedStatementResultHandler() {
				@Override
				public void execute(Object obj, PreparedStatement pst, ResultSet rs) throws SQLException, IOException {
					// update 2026-9-5 移除按paramsType==TIMESTAMP跳过绑定的sqlserver分支:
					// rowversion的排除已上收到语句生成与调用方参数过滤(目标库元数据校准判据),
					// 语句占位符与参数严格1:1,此层按类型跳过反而造成占位符缺参错位
					setParamsValue(typeHandler, conn, profile, pst, params, paramsType, 0);
					// update 2026-9-10 返回update的记录数量
					// 改用executeUpdate返回值(JDBC规范即影响行数):sqlite-jdbc
					// 的getUpdateCount()恒返回0(驱动实现缺陷,update/delete/executeSql计数全部
					// 失真为0,实测),executeUpdate返回值各驱动均正确
					long update = pst.executeUpdate();
					// update 2026-12-18 IoTDB JDBC executeUpdate 成功时恒返回0(不回传影响行数),
					// 仅INSERT按1行兜底,其余语句保留驱动原值(见iotdbInsertFallback)
					this.setResult(Long.valueOf(iotdbInsertFallback && update == 0 ? 1L : update));
				}
			});
			if (result != null) {
				updateCounts = (Long) result;
			}
			return updateCounts;
		} catch (Exception e) {
			// update 2026-9-18 与batchUpdateByJdbc范式对齐:已切换为手动提交的场景失败必须回滚——
			// 否则finally中恢复autoCommit(true)按JDBC规范会提交当前事务,调用方收到异常却已有数据落库
			if (hasSetAutoCommit && !autoCommit.booleanValue()) {
				rollbackQuietly(conn);
			}
			throw e;
		} finally {
			// update 2026-9-18 autoCommit恢复移入finally:原仅在成功路径恢复,异常时连接带着
			// 被改写的提交方式归还池化连接(池复位不保证),污染后续无关请求
			if (hasSetAutoCommit) {
				try {
					conn.setAutoCommit(!autoCommit);
				} catch (SQLException se) {
					logger.error(se.getMessage(), se);
				}
			}
		}
	}

	public static Object insertReturnPrimaryKey(TypeHandler typeHandler, final String executeSql, final Object[] params,
			final Integer[] paramsType, final String primaryField, final Connection conn, final DBProfile profile,
			final Boolean autoCommit, boolean processWord) throws Exception {
		int dbType = profile.getDbType();
		// update 2026-12-18 IoTDB 表模型没有自增/序列主键与生成键回填(INSERT 不自动生成 time 与 TAG 列),
		// 且其 JDBC 仅实现 prepareStatement(String),列名数组重载直接抛 "Does not support prepareStatement";
		// 明确拒绝而非暴露驱动原文
		if (dbType == DBType.IOTDB) {
			throw new UnsupportedOperationException(
					"IoTDB table model has no auto-increment/sequence primary key or generated-key retrieval (INSERT does not auto-generate time or TAG columns); insertReturnPrimaryKey is not supported; please use the ASSIGN strategy and write via save/executeSql!");
		}
		// 对sql进行关键词符号替换
		String realSql = processWord ? ReservedWordsUtil.convertSql(executeSql, dbType) : executeSql;
		SqlExecuteStat.showSql("execute sql=", realSql, params);
		boolean hasSetAutoCommit = false;
		if (autoCommit != null) {
			if (!autoCommit == conn.getAutoCommit()) {
				conn.setAutoCommit(autoCommit);
				hasSetAutoCommit = true;
			}
		}
		try {
			PreparedStatement pst = conn.prepareStatement(realSql,
					new String[] { DataSourceUtils.getReturnPrimaryKeyColumn(primaryField, dbType) });
			// 设置全局statementTimeout，默认为null
			if (SqlToyConstants.defaultStatementTimeout != null && SqlToyConstants.defaultStatementTimeout > 0) {
				pst.setQueryTimeout(SqlToyConstants.defaultStatementTimeout);
			}
			Object result = preparedStatementProcess(null, pst, null, new PreparedStatementResultHandler() {
				@Override
				public void execute(Object obj, PreparedStatement pst, ResultSet rs) throws SQLException, IOException {
					// update 2026-9-5 移除按paramsType==TIMESTAMP跳过绑定的sqlserver分支(同executeSql,
					// rowversion排除已上收到语句生成与调用方参数过滤,占位符与参数严格1:1)
					setParamsValue(typeHandler, conn, profile, pst, params, paramsType, 0);
					pst.execute();
					ResultSet keyResult = pst.getGeneratedKeys();
					if (keyResult != null) {
						while (keyResult.next()) {
							this.setResult(keyResult.getObject(1));
						}
						keyResult.close();
					}
					// 返回update的记录数量
					SqlExecuteStat.debug("execution result", "insertReturnPrimaryKey affected rows: {}!",
							Long.valueOf(pst.getUpdateCount()));
				}
			});
			return result;
		} catch (Exception e) {
			// update 2026-9-18 与executeSql/batchUpdateByJdbc范式对齐:手动提交场景失败必须回滚,
			// 避免finally恢复autoCommit(true)时按JDBC规范隐式提交当前事务
			if (hasSetAutoCommit && !autoCommit.booleanValue()) {
				rollbackQuietly(conn);
			}
			throw e;
		} finally {
			// update 2026-9-18 autoCommit恢复移入finally:异常路径连接不再带被改写的提交方式归还池
			if (hasSetAutoCommit) {
				try {
					conn.setAutoCommit(!autoCommit);
				} catch (SQLException se) {
					logger.error(se.getMessage(), se);
				}
			}
		}
	}

	/**
	 * 转换主键数据类型(主键生成只支持数字和字符串类型)
	 * 
	 * @param idValue 原始主键值，null返回null
	 * @param idType  目标类型全名或简称，如java.lang.String、long、int等；空白时原值返回
	 * @return 转换后的主键值，类型无法识别时原值返回
	 */
	public static Object convertIdValueType(Object idValue, String idType) {
		if (idValue == null) {
			return null;
		}
		if (StringUtil.isBlank(idType)) {
			return idValue;
		}
		// 按照优先顺序对比
		if ("java.lang.string".equals(idType)) {
			return idValue.toString();
		}
		if ("java.lang.integer".equals(idType)) {
			return Integer.valueOf(idValue.toString());
		}
		if ("java.lang.long".equals(idType)) {
			return Long.valueOf(idValue.toString());
		}
		if ("java.math.biginteger".equals(idType)) {
			return new BigInteger(idValue.toString());
		}
		if ("java.math.bigdecimal".equals(idType)) {
			return new BigDecimal(idValue.toString());
		}
		if ("long".equals(idType)) {
			return Long.valueOf(idValue.toString()).longValue();
		}
		if ("int".equals(idType)) {
			return Integer.valueOf(idValue.toString()).intValue();
		}
		if ("java.lang.short".equals(idType)) {
			return Short.valueOf(idValue.toString());
		}
		if ("short".equals(idType)) {
			return Short.valueOf(idValue.toString()).shortValue();
		}
		return idValue;
	}

	/**
	 * 判断是否内包含union 查询(转义约定经DBProfile/运行上下文自动解析, 配置解析期等已知方言的场景请用带backslashEscape的重载)
	 * 
	 * @param sql            sql语句
	 * @param clearMistyChar true剔除子查询和括号内容后再判断(只判断最外层)，false直接匹配union关键词
	 * @return true表示存在union查询
	 */
	public static boolean hasUnion(String sql, boolean clearMistyChar) {
		// update 2026-9-10 未显式给定转义约定时统一经DBProfile(真实连接档案)/运行上下文解析
		return hasUnion(sql, clearMistyChar, SqlConfigParseUtils.isBackslashEscape(null));
	}

	/**
	 * 判断是否内包含union 查询,即是否是select * from (select * from t union select * from t2 )
	 * 形式的查询,将所有()剔除后判定是否有union 存在
	 * 字面量内容不参与判定:先将'...'字面量内部掩为等长空白,规避字面量内的union、'('、')'误报或干扰括号剔除
	 * 
	 * @param sql             sql语句
	 * @param clearMistyChar  true剔除子查询和括号内容后再判断(只判断最外层)，false直接匹配union关键词
	 * @param backslashEscape true时字面量内\'不终结字面量(mysql系),掩码须与方言一致否则\'后错位
	 * @return true表示存在union查询
	 */
	public static boolean hasUnion(String sql, boolean clearMistyChar, boolean backslashEscape) {
		return hasSetKeyword(sql, clearMistyChar, backslashEscape, UNION_PATTERN);
	}

	/**
	 * 判断是否包含任意集合运算(union/intersect/except/minus),口径与 hasUnion 一致: 剔除
	 * with、子查询与括号、掩码字面量后只判定最外层是否出现集合关键字。
	 *
	 * @param sql            sql语句
	 * @param clearMistyChar true剔除子查询和括号内容后再判断(只判断最外层)
	 * @return true表示存在集合运算查询
	 */
	public static boolean hasSetOperation(String sql, boolean clearMistyChar) {
		return hasSetOperation(sql, clearMistyChar, SqlConfigParseUtils.isBackslashEscape(null));
	}

	public static boolean hasSetOperation(String sql, boolean clearMistyChar, boolean backslashEscape) {
		return hasSetKeyword(sql, clearMistyChar, backslashEscape, SET_OPERATION_PATTERN);
	}

	/**
	 * 集合关键字通用判定:hasUnion 与 hasSetOperation 共用同一套剔除/掩码逻辑, 仅匹配的关键字模式不同。
	 */
	private static boolean hasSetKeyword(String sql, boolean clearMistyChar, boolean backslashEscape,
			Pattern keywordPattern) {
		if (!StringUtil.matches(sql, keywordPattern)) {
			return false;
		}
		// 存在with as ，先剔除(hasWith基于字面量掩码串判定,字面量内的with xx as (不触发剔除)
		if (SqlConfigParseUtils.hasWith(sql, backslashEscape)) {
			SqlWithAnalysis sqlWith = new SqlWithAnalysis(sql, backslashEscape);
			sql = sqlWith.getRejectWithSql();
		}
		// update 2026-11-10 首尾各补空白:尾部补空白保证集合关键字紧邻括号(如 except(select ...))时,
		// 括号内容被剔除后关键字落在串尾仍满足模式的尾部\W边界(原实现只补首部,该写法漏判为无集合运算,
		// 使sqlserver分页仍把order by直接追加在except之后报Msg 104);尾部补空白不改变任何向前偏移
		String tmpSql = BLANK + (clearMistyChar ? clearMistyChars(sql, BLANK) : sql) + BLANK;
		// 字面量内容掩为等长空白,掩码串与原串等长,位置偏移不受影响
		tmpSql = SqlConfigParseUtils.maskLiterals(tmpSql, backslashEscape);
		StringBuilder lastSql = new StringBuilder(tmpSql);
		// 找到第一个select 所对称的from位置，排查掉子查询中的内容
		int fromIndex = StringUtil.getSymMarkMatchIndex(SELECT_REGEX, FROM_REGEX, tmpSql.toLowerCase(Locale.ROOT), 0);
		if (fromIndex != -1) {
			lastSql.delete(0, fromIndex);
		}
		// 删除所有对称的括号中的内容
		int start = lastSql.indexOf("(");
		int symMarkEnd;
		while (start != -1) {
			symMarkEnd = StringUtil.getSymMarkIndex("(", ")", lastSql.toString(), start);
			if (symMarkEnd != -1) {
				lastSql.delete(start, symMarkEnd + 1);
				start = lastSql.indexOf("(");
			} else {
				break;
			}
		}
		if (StringUtil.matches(lastSql.toString(), keywordPattern)) {
			return true;
		}
		return false;
	}

	/**
	 * 转化对象字段名称为数据库字段名称
	 * 
	 * @param entityMeta 实体对象元数据(含属性与数据库列名对照)
	 * @param sql        含对象属性名称的sql语句
	 * @return 属性名称替换为数据库列名后的sql语句，sql空白时原样返回
	 */
	public static String convertFieldsToColumns(EntityMeta entityMeta, String sql) {
		if (StringUtil.isBlank(sql)) {
			return sql;
		}
		// update 2026-9-15 修复缓存key跨表碰撞:原tableName+"_"+sql为可歧义拼接(表"staff"+sql
		// "info_x"与表"staff_info"+sql "x"产生相同key,后调用者命中前者缓存得到错误转换结果),
		// 改用表名与sql中均不可能出现的\u0000作分隔符
		boolean backslashEscape = SqlConfigParseUtils.isBackslashEscape(null);
		String key = buildConvertFieldsCacheKey(entityMeta, sql, backslashEscape);
		// update 2026-9-9 从缓存中直接获取,避免每次都处理提升效率
		// 单次get判空替代containsKey+get双查找
		String cachedSql = convertSqlMap.get(key);
		if (cachedSql != null) {
			return cachedSql;
		}
		String[] fields = entityMeta.getFieldsArray(false);
		StringBuilder sqlBuff = new StringBuilder();
		// 末尾补齐一位空白,便于后续取index时避免越界
		String realSql = sql.concat(BLANK);
		// update 2026-9-15 修复字面量未掩码:'...'字符串字面量内的字段名不应被转换
		// (如remark='staffName'此前被误转为remark='STAFF_NAME')。检索定位在maskLiterals
		// 等长掩码串上进行(字面量内容置空白后不再命中,偏移与原串一致,截取拼接仍用原串,
		// 输出无需"还原"环节);backslashEscape取值与hasUnion同款约定(全局开关>真实连接
		// 档案>运行时上下文dbType,无上下文按标准SQL语义)
		String maskedSql = SqlConfigParseUtils.maskLiterals(realSql, backslashEscape);
		// maskLiterals无单引号快速通道返回原引用,据此判定是否存在字面量:无字面量时检索
		// 直接落在realSql上,不维护平行掩码串;有字面量时掩码串随替换同步拼接(两串等长且
		// 偏移一致,替换段在两串中同位置同内容,字面量掩码段随片段原样平移),整个方法
		// 仅在入口调用一次maskLiterals,免除每轮替换后重扫
		StringBuilder maskedBuff = (maskedSql != realSql) ? new StringBuilder() : null;
		int start = 0;
		int index;
		String preSql;
		String columnName;
		char preChar, tailChar;
		String varSql;
		boolean isBlank;
		// 转换sql中的对应 vo属性为具体表字段
		for (String field : fields) {
			columnName = entityMeta.getColumnName(field);
			// 对象属性和(表字段一致且非关键词),无需处理
			if (columnName != null
					&& (!columnName.equalsIgnoreCase(field) || ReservedWordsUtil.isKeyWord(columnName))) {
				start = 0;
				// 定位匹配到field,判断匹配的前一位和后一位字符,前一位是:的属于条件,且都不能是字符和数字以及下划线
				index = StringUtil.indexOfIgnoreCase(maskedSql, field, start);
				while (index != -1) {
					preSql = realSql.substring(start, index);
					isBlank = false;
					if (StringUtil.matches(preSql, "\\s$")) {
						isBlank = true;
					}
					varSql = preSql.trim();
					// 首位字符不是数字(48~57)、(A-Z|a-z)字母(65~90,97~122)、下划线(95)、冒号(58)
					if (!"".equals(varSql)) {
						preChar = varSql.charAt(varSql.length() - 1);
					} else {
						preChar = ' ';
					}
					tailChar = realSql.charAt(index + field.length());
					// 非条件参数(58为冒号),结尾字符不能是数字、字母和(
					if (((isBlank && preChar != 58) || (preChar > 58 && preChar < 65)
							|| (preChar > 90 && preChar < 97 && preChar != 95) || preChar < 48 || preChar > 122)
							&& ((tailChar > 58 && tailChar < 65) || (tailChar > 90 && tailChar < 97 && tailChar != 95)
									|| (tailChar < 48 && tailChar != 40) || tailChar > 122)) {
						// 含关键词处理(引号类标识符前缀直接拼接原始列名,其余按保留字包裹)
						String convertedCol = (preSql.endsWith("[") || preSql.endsWith("`") || preSql.endsWith("\""))
								? columnName
								: ReservedWordsUtil.convertWord(columnName, null);
						sqlBuff.append(preSql).append(convertedCol);
						// 掩码串同步拼接:同偏移片段+同列名文本,保持两串等长对齐
						if (maskedBuff != null) {
							maskedBuff.append(maskedSql, start, index).append(convertedCol);
						}
						start = index + field.length();
					}
					index = StringUtil.indexOfIgnoreCase(maskedSql, field, index + field.length());
				}
				if (start > 0) {
					sqlBuff.append(realSql.substring(start));
					realSql = sqlBuff.toString();
					sqlBuff.delete(0, sqlBuff.length());
					if (maskedBuff != null) {
						maskedBuff.append(maskedSql.substring(start));
						maskedSql = maskedBuff.toString();
						maskedBuff.delete(0, maskedBuff.length());
					} else {
						// 无字面量时掩码串即原串(同一引用),重建后同步指向新串防止检索陈旧内容
						maskedSql = realSql;
					}
				}
			}
		}
		// update 2026-11-10 放入缓存(key含动态拼接的sql条件,设容量上限防止无界增长):
		// 超限时回收约1/4后继续写入,避免"超限即永久不缓存"让动态sql每次重算的性能悬崖
		CollectionUtil.putBounded(convertSqlMap, key, realSql, CONVERT_SQL_CACHE_MAX_SIZE);
		return realSql;
	}

	/**
	 * 转换结果依赖字面量反斜杠语义与全局保留字状态,二者必须进入静态缓存key。
	 * schemaTable隔离不同schema下的同名表,entityClass隔离同表不同实体映射(无需逐字段构造映射段);
	 * 同实体类的字段映射由注解固定,与类名绑定。
	 */
	private static String buildConvertFieldsCacheKey(EntityMeta entityMeta, String sql, boolean backslashEscape) {
		StringBuilder key = new StringBuilder(sql.length() + 96);
		key.append(entityMeta.getSchemaTable(null, null)).append('\u0000');
		Class entityClass = entityMeta.getEntityClass();
		key.append(entityClass == null ? "" : entityClass.getName()).append('\u0000');
		key.append(backslashEscape ? '1' : '0').append('\u0000');
		key.append(ReservedWordsUtil.getVersion()).append('\u0000');
		return key.append('\u0000').append(sql).toString();
	}

	/**
	 * 组合动态条件
	 * 
	 * @param entityMeta 实体对象元数据
	 * @return 形如" 1=1 #[and col=:field]..."的动态条件串(未赋值的条件执行时自动剔除)
	 */
	public static String wrapWhere(EntityMeta entityMeta) {
		String[] fields = entityMeta.getFieldsArray(false);
		StringBuilder sqlBuff = new StringBuilder(" 1=1 ");
		String columnName;
		for (String field : fields) {
			columnName = ReservedWordsUtil.convertWord(entityMeta.getColumnName(field), null);
			sqlBuff.append("#[and ").append(columnName).append("=:").append(field).append("]");
		}
		return sqlBuff.toString();
	}

	/**
	 * 针对对象查询补全sql中的select * from table 部分,适度让代码中的sql简短一些(并不推荐)
	 * 
	 * @param sqlToyContext sqltoy上下文，用于获取实体元数据
	 * @param entityClass   实体对象类型
	 * @param sql           简写形式的sql语句(如from table、where、and xxx等)
	 * @return 补全后的完整sql语句，已含select/with/call开头或非实体类型时原样返回
	 */
	public static String completionSql(SqlToyContext sqlToyContext, Class entityClass, String sql) {
		if (null == entityClass || SqlConfigParseUtils.isNamedQuery(sql)) {
			return sql;
		}
		String sqlLow = sql.toLowerCase(Locale.ROOT).trim();
		// 包含了select 或with as、show、desc 模式开头直接返回
		if (StringUtil.matches(sqlLow, "^(select|with|show|desc)\\W")) {
			return sql;
		}
		// 存储过程模式直接返回
		if (StringUtil.matches(sqlLow, "^\\{?\\W*call\\W+")) {
			return sql;
		}
		// 非entity实体类型
		if (!sqlToyContext.isEntity(entityClass)) {
			// from 开头补齐select *
			if (StringUtil.matches(sqlLow, "^from\\W")) {
				return "select * ".concat(sql);
			}
			return sql;
		}
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(entityClass);
		// from 开头补齐select col1,col2,...
		if (StringUtil.matches(sqlLow, "^from\\W")) {
			return "select ".concat(entityMeta.getAllColumnNames()).concat(BLANK).concat(sql);
		}
		// 没有where和from(排除 select * from table),补齐select * from table where
		if (!StringUtil.matches(BLANK.concat(sqlLow), "\\W(from|where)\\W")) {
			if (StringUtil.matches(sqlLow, "^(and|or)\\W")) {
				return "select ".concat(entityMeta.getAllColumnNames()).concat(" from ")
						.concat(entityMeta.getSchemaTable(null, null)).concat(" where 1=1 ").concat(sql);
			}
			return "select ".concat(entityMeta.getAllColumnNames()).concat(" from ")
					.concat(entityMeta.getSchemaTable(null, null)).concat(" where ").concat(sql);
		}
		// where开头 补齐select * from
		if (StringUtil.matches(sqlLow, "^where\\W")) {
			return "select ".concat(entityMeta.getAllColumnNames()).concat(" from ")
					.concat(entityMeta.getSchemaTable(null, null)).concat(BLANK).concat(sql);
		}
		return sql;
	}

	/**
	 * 判断sql中是否存在lock锁
	 * 
	 * @param sql    sql语句，null返回false
	 * @param dbType 数据库类型，sqlserver需判断with(rowlock)等形式，参见DataSourceUtils.DBType
	 * @return true表示存在for update或对应的锁标记
	 */
	public static boolean hasLock(String sql, Integer dbType) {
		if (sql == null) {
			return false;
		}
		// 字面量内容不参与判定:规避字面量内的for update/with(rowlock...)文本误判为已存在锁而跳过加锁
		String maskedSql = SqlConfigParseUtils.maskLiterals(sql, false);
		if (StringUtil.matches(maskedSql, "(?i)\\s+for\\s+update")) {
			return true;
		}
		// sqlserver
		if (dbType != null && dbType.intValue() == DBType.SQLSERVER) {
			if (StringUtil.matches(maskedSql,
					"(?i)with\\s*\\(\\s*(rowlock|xlock|updlock|holdlock|nolock|readpast)?\\,?\\s*(rowlock|xlock|updlock|holdlock|nolock|readpast)\\s*\\)")) {
				return true;
			}
		}
		return false;
	}

	/**
	 * 处理sqlserver default值为((value))问题
	 * 
	 * @param defaultValue 数据库元数据中的字段默认值表达式
	 * @return 去除外层括号、引号和::text等类型转换后的默认值，NULL::类型转换返回null，null输入返回null
	 */
	public static String clearDefaultValue(String defaultValue) {
		if (defaultValue == null) {
			return null;
		}
		// 按原默认值返回
		if ("".equals(defaultValue.trim())) {
			return defaultValue;
		}
		String result = defaultValue.trim();
		if (result.toUpperCase(Locale.ROOT).startsWith("NULL::") && StringUtil.matches(result, PG_CAST_PATTERN)) {
			return null;
		}
		// 先去除最外层的::text等,比如(x)::text
		result = PG_CAST_PATTERN.matcher(result).replaceAll("").trim();
		// 再去除()、(())
		String[][] wrappers = { { "((", "))" }, { "(", ")" }, { "'", "'" }, { "\"", "\"" } };
		for (String[] wrap : wrappers) {
			String pre = wrap[0];
			String suf = wrap[1];
			if (result.startsWith(pre) && result.endsWith(suf)) {
				result = result.substring(pre.length(), result.length() - suf.length()).trim();
				break;
			}
		}
		// 再去除::text、::double precision、::char(10)、::numeric(10,2)结尾内容
		result = PG_CAST_PATTERN.matcher(result).replaceAll("").trim();
		return result;
	}

	/**
	 * 替换换行、回车、tab符号;\r 换行、\t tab符合、\n 回车
	 * 
	 * @param source 原始字符串，null返回null
	 * @param target 用于替换的字符或字符串
	 * @return 替换后的字符串(回车换行前后空白一并剔除)
	 */
	public static String clearMistyChars(String source, String target) {
		return clearMistyChars(source, target, false);
	}

	/**
	 * @description 压缩sql结构空白:换行前后空白与制表符替换为target,字符串/标识符内部原样保留
	 *              (原实现全串replaceAll,多行字面量的换行、缩进、Tab会被静默改写)
	 * @param source          原始sql
	 * @param target          替换字符
	 * @param backslashEscape true时单引号内的\'为转义(mysql系)
	 * @return 压缩后的sql
	 */
	public static String clearMistyChars(String source, String target, boolean backslashEscape) {
		if (source == null) {
			return null;
		}
		String replacement = (target == null) ? "" : target;
		boolean targetBlank = !replacement.isEmpty() && Character.isWhitespace(replacement.charAt(0));
		StringBuilder out = new StringBuilder(source.length());
		int n = source.length();
		int i = 0;
		// 记录输出末尾连续的结构空白起点,换行时需连同换行前空白一起替换
		int outsideWsStart = -1;
		while (i < n) {
			char c = source.charAt(i);
			// PostgreSQL E'...'转义字符串
			if (isEscapeStringStart(source, i)) {
				int end = findQuotedEnd(source, i + 1, '\'', true);
				end = (end < 0) ? n : end;
				out.append(source, i, end);
				i = end;
				outsideWsStart = -1;
				continue;
			}
			// PostgreSQL $tag$...$tag$
			if (c == '$') {
				int end = findDollarQuoteEnd(source, i);
				if (end > i) {
					out.append(source, i, end);
					i = end;
					outsideWsStart = -1;
					continue;
				}
			}
			// Oracle q'[...]'等q-quote
			if ((c == 'q' || c == 'Q') && i + 1 < n && source.charAt(i + 1) == '\'') {
				int end = findQQuoteEnd(source, i);
				if (end > i) {
					out.append(source, i, end);
					i = end;
					outsideWsStart = -1;
					continue;
				}
			}
			if (c == '\'' || c == '"' || c == '`') {
				int end = findQuotedEnd(source, i, c, backslashEscape);
				end = (end < 0) ? n : end;
				out.append(source, i, end);
				i = end;
				outsideWsStart = -1;
				continue;
			}
			if (c == '[') {
				// update 2026-12-08 #[...]动态段按"["/"]"成对定位,
				// 避免段内[:ids[i]]的"]"提前收尾后把引号误当字符串起点、后续结构空白不再压缩
				int end = (i > 0 && source.charAt(i - 1) == '#') ? findPseudoSegmentEnd(source, i)
						: findQuotedEnd(source, i, ']', false);
				end = (end < 0) ? n : end;
				out.append(source, i, end);
				i = end;
				outsideWsStart = -1;
				continue;
			}
			if (c == '\r' || c == '\n') {
				// 等价于 \s*(\r|\n)\s* -> target,但只作用于字面量外部
				if (outsideWsStart >= 0) {
					out.setLength(outsideWsStart);
				}
				i++;
				while (i < n && Character.isWhitespace(source.charAt(i))) {
					i++;
				}
				out.append(replacement);
				outsideWsStart = targetBlank ? out.length() - replacement.length() : -1;
				continue;
			}
			if (c == '\t') {
				// 与旧实现一致:每个tab替换为target;字面量内已在上面整体复制
				out.append(replacement);
				outsideWsStart = targetBlank ? out.length() - replacement.length() : -1;
				i++;
				continue;
			}
			if (Character.isWhitespace(c)) {
				if (outsideWsStart < 0) {
					outsideWsStart = out.length();
				}
				out.append(c);
				i++;
				continue;
			}
			out.append(c);
			outsideWsStart = -1;
			i++;
		}
		return out.toString();
	}

	/**
	 * 获取数据库时间字符串
	 * 
	 * @param dbType              数据库类型，参见DataSourceUtils.DBType
	 * @param fieldMeta           字段元数据(含字段名称和类型)
	 * @param createSqlTimeFields 需要通过数据库时间填充的字段名称集合
	 * @return 对应数据库的当前时间函数表达式(如current_timestamp)，字段不在集合内或非时间类型返回null
	 */
	public static String getDBTime(Integer dbType, FieldMeta fieldMeta, IgnoreCaseSet createSqlTimeFields) {
		if (fieldMeta == null || createSqlTimeFields == null || createSqlTimeFields.isEmpty()) {
			return null;
		}
		int fieldType = fieldMeta.getType();
		// update 2026-9-15 统一需要处理的字段
		// fieldType字符串比较忽略大小写:实际VO的fieldType为驼峰
		// (java.time.LocalTime/LocalDate),原全小写常量比较永远不成立,时间字段携带
		// 驼峰fieldType时分支失灵(实测localdate形态落到current_timestamp)
		String realFieldType = (fieldMeta.getFieldType() == null) ? ""
				: fieldMeta.getFieldType().toLowerCase(java.util.Locale.ROOT);
		// 统一需要处理的字段、且是日期、时间类型
		if (createSqlTimeFields.contains(fieldMeta.getFieldName()) && (fieldType == java.sql.Types.DATE
				|| fieldType == java.sql.Types.TIME || fieldType == java.sql.Types.TIME_WITH_TIMEZONE
				|| fieldType == java.sql.Types.TIMESTAMP || fieldType == java.sql.Types.TIMESTAMP_WITH_TIMEZONE)) {
			// update 2026-12-15 IoTDB 2.0.12 实测仅支持 now(),不支持 current_timestamp/
			// current_date/current_time 关键字
			if (dbType == DBType.IOTDB) {
				return "now()";
			}
			// 只支持now
			if (dbType == DBType.CLICKHOUSE) {
				return "now()";
			}
			// time
			if (fieldType == java.sql.Types.TIME || fieldType == java.sql.Types.TIME_WITH_TIMEZONE
					|| "java.time.localtime".equals(realFieldType) || "java.sql.time".equals(realFieldType)) {
				if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.TIDB
						|| dbType == DBType.SQLITE || dbType == DBType.H2 || dbType == DBType.POSTGRESQL
						|| dbType == DBType.POSTGRESQL14 || dbType == DBType.KINGBASE || dbType == DBType.DB2
						|| dbType == DBType.OCEANBASE || dbType == DBType.DORIS || dbType == DBType.STARROCKS) {
					return "current_time";
				} else if (dbType == DBType.GAUSSDB || dbType == DBType.OPENGAUSS || dbType == DBType.MOGDB
						|| dbType == DBType.VASTBASE || dbType == DBType.STARDB || dbType == DBType.OSCAR) {
					return "now()";
				} else if (dbType == DBType.SQLSERVER) {
					return "getdate()";
				} else {
					return "current_timestamp";
				}
			} // timestamp
			else if ("java.time.localdate".equals(realFieldType)) {
				if (dbType == DBType.SQLSERVER) {
					return "getdate()";
				}
				return "current_date";
			} else {
				return "current_timestamp";
			}
		}
		return null;
	}

	/**
	 * 验证sql in的参数,要么是''形式的字符，要么是数字
	 * 
	 * @param argValue 待验证的in参数内容(如'1','2'或1,2)
	 * @return true表示格式合法可直接拼入in子句，单个数字等不合规场景返回false(回退参数化)
	 */
	public static boolean validateInArg(String argValue) {
		String argTrim = WHITESPACE_PATTERN.matcher(argValue).replaceAll("");
		String[] args = null;
		// 判断是否有逗号分割
		if (argTrim.indexOf(",") != -1) {
			// 以逗号开始或结束不符合in的写法
			if (argTrim.startsWith(",") || argTrim.endsWith(",")) {
				return false;
			}
			// 分割成数组进行检查
			args = argTrim.split("\\,");
		} else {
			// 单个字符串组成单一数组，形成统一的检查格式
			args = new String[] { argTrim };
		}
		// 1：char;2:string;3:数字
		int argType = 3;
		if (args[0].startsWith("'") && args[0].endsWith("'")) {
			argType = 1;
		} else if (args[0].startsWith("\"") && args[0].endsWith("\"")) {
			argType = 2;
		}
		// 无逗号分隔符，且是数子 不能直接in (123) 输出，返回false，依旧以pst.setString(index,"123")设置条件值
		if (argType == 3 && args.length == 1) {
			return false;
		}
		for (String item : args) {
			if (argType == 1) {
				if (!item.startsWith("'") || !item.endsWith("'")) {
					return false;
				}
				// 引号包裹项必须恰好一对引号且不含反斜杠:多于一对引号意味着值内拼接了额外字面量
				// ('a' or sleep(5)--'形式),反斜杠在MySQL等方言会转义收尾引号提前闭合字面量,一律回退参数化
				if (item.indexOf('\\') != -1 || StringUtil.matchCnt(item, ONE_QUOTA, 0) != 2) {
					return false;
				}
			} else if (argType == 2) {
				if (!item.startsWith("\"") || !item.endsWith("\"")) {
					return false;
				}
				// 双引号同理,\"转义可提前闭合(MySQL ANSI_QUOTES等场景),多余引号即拼接,回退参数化
				if (item.indexOf('\\') != -1 || StringUtil.matchCnt(item, DOUBLE_QUOTA, 0) != 2) {
					return false;
				}
			} else if (!NumberUtil.isNumber(item)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * 将参数值转成字符传
	 * 
	 * @param sqlArgValue        待转换的参数值，null返回"null"
	 * @param addSingleQuotation 是否加单引号
	 * @return 参数值对应的字符串形式(字符和日期时间类型按需加单引号，数组集合转逗号分隔)
	 */
	public static String toSqlString(Object sqlArgValue, boolean addSingleQuotation) {
		if (sqlArgValue == null) {
			return "null";
		}
		// 参数前面是否是条件比较符号，如果是比较符号针对日期、字符串加单引号
		String sign = addSingleQuotation ? "'" : "";
		String valueStr;
		int nanoValue;
		String timeStr;
		Object paramValue;
		if (sqlArgValue instanceof Enum) {
			paramValue = BeanUtil.getEnumValue(sqlArgValue);
		} else {
			paramValue = sqlArgValue;
		}
		if (paramValue instanceof CharSequence) {
			valueStr = sign + paramValue + sign;
		} else if (paramValue instanceof Timestamp) {
			valueStr = sign + DateUtil.formatDate(paramValue, "yyyy-MM-dd HH:mm:ss.SSS") + sign;
		} else if (paramValue instanceof LocalDateTime) {
			nanoValue = ((LocalDateTime) paramValue).getNano();
			if (nanoValue > 0) {
				if (SqlToyConstants.localDateTimeFormat != null
						&& !SqlToyConstants.localDateTimeFormat.equals("auto")) {
					timeStr = DateUtil.formatDate(paramValue, SqlToyConstants.localDateTimeFormat);
				} else {
					timeStr = DateUtil.formatDate(paramValue, "yyyy-MM-dd HH:mm:ss") + DateUtil.processNano(nanoValue);
				}
			} else {
				timeStr = DateUtil.formatDate(paramValue, "yyyy-MM-dd HH:mm:ss");
			}
			valueStr = sign + timeStr + sign;
		} else if (paramValue instanceof LocalDate) {
			valueStr = sign + DateUtil.formatDate(paramValue, "yyyy-MM-dd") + sign;
		} else if (paramValue instanceof LocalTime) {
			nanoValue = ((LocalTime) paramValue).getNano();
			if (nanoValue > 0) {
				if (SqlToyConstants.localTimeFormat != null && !SqlToyConstants.localTimeFormat.equals("auto")) {
					timeStr = DateUtil.formatDate(paramValue, SqlToyConstants.localTimeFormat);
				} else {
					timeStr = DateUtil.formatDate(paramValue, "HH:mm:ss") + DateUtil.processNano(nanoValue);
				}
			} else {
				timeStr = DateUtil.formatDate(paramValue, "HH:mm:ss");
			}
			valueStr = sign + timeStr + sign;
		} else if (paramValue instanceof Time) {
			valueStr = sign + DateUtil.formatDate(paramValue, "HH:mm:ss") + sign;
		} else if (paramValue instanceof Date) {
			valueStr = sign + DateUtil.formatDate(paramValue, "yyyy-MM-dd HH:mm:ss") + sign;
		} else if (paramValue.getClass().isArray() && !(paramValue instanceof byte[])) {
			// update 2026-11-21 原始类型数组装箱后渲染(此前走""+paramValue输出"[I@.."乱码);
			// byte[]除外(二进制语义,见toSqlLogStr同款注释)
			valueStr = combineArray(CollectionUtil.convertArray(paramValue));
		} else if (paramValue instanceof Collection) {
			valueStr = combineArray(((Collection) paramValue).toArray());
		} else {
			valueStr = "" + paramValue;
		}
		return valueStr;
	}

	/**
	 * 将参数值转成字符传
	 *
	 * @param sqlArgValue        待转换的参数值，null返回"null"
	 * @param preSql             前面的sql片段
	 * @param addSingleQuotation 是否加单引号
	 * @param dbType             数据库方言
	 * @return 参数值对应的字符串形式，日期时间类型且需要引号时按数据库方言包上转日期函数
	 */
	public static String toSqlLogStr(Object sqlArgValue, String preSql, boolean addSingleQuotation, int dbType) {
		// update 2026-11-21 数组/集合参数不按方言分派,维持逗号串形态:@loop宏经此方法将值
		// 拼入真实执行sql,数组分派(arrayLogDispatch)仅日志拟合入口(fitSqlParams)启用
		return toSqlLogStr(sqlArgValue, preSql, addSingleQuotation, dbType, false);
	}

	/**
	 * 将参数值转成字符传
	 *
	 * @param sqlArgValue        待转换的参数值，null返回"null"
	 * @param preSql             前面的sql片段
	 * @param addSingleQuotation 是否加单引号
	 * @param dbType             数据库方言
	 * @param arrayLogDispatch   update 2026-11-21 标量比较符位置的数组/集合参数是否按方言
	 *                           分派输出(见toArrayLogStr),true仅用于日志拟合(fitSqlParams),
	 *                           拼接真实sql的场景(@loop宏)必须传false维持逗号串形态
	 * @return 参数值对应的字符串形式，日期时间类型且需要引号时按数据库方言包上转日期函数
	 */
	public static String toSqlLogStr(Object sqlArgValue, String preSql, boolean addSingleQuotation, int dbType,
			boolean arrayLogDispatch) {
		if (sqlArgValue == null) {
			return "null";
		}
		// 参数前面是否是条件比较符号，如果是比较符号针对日期、字符串加单引号
		String sign = addSingleQuotation ? "'" : "";
		String valueStr;
		int nanoValue;
		// 1:day,2:dateTime;3,timestamp;4:time;5:time(3) 毫秒
		int dateType = -1;
		String timeStr;
		Object paramValue;
		if (sqlArgValue instanceof Enum) {
			paramValue = BeanUtil.getEnumValue(sqlArgValue);
		} else {
			paramValue = sqlArgValue;
		}
		if (paramValue instanceof CharSequence) {
			valueStr = sign + paramValue + sign;
		} else if (paramValue instanceof Timestamp) {
			valueStr = sign + DateUtil.formatDate(paramValue, "yyyy-MM-dd HH:mm:ss.SSS") + sign;
			dateType = 3;
		} else if (paramValue instanceof LocalDateTime) {
			nanoValue = ((LocalDateTime) paramValue).getNano();
			if (nanoValue > 0) {
				// update 2026-9-15 决策记录:生产默认配置下(SqlToyContext.initialize覆写常量为
				// "yyyy-MM-dd HH:mm:ss",有意向后兼容)走上方固定格式分支,输出恒19字符→dateType
				// 恒为2,小数秒被格式化丢弃,下方dateType=3的方言分派(TO_TIMESTAMP FF3/FF、pg
				// MS/US、mysql %f等)仅对java.sql.Timestamp(硬编码.SSS)或显式配置"auto"可达,
				// 属预期行为勿"修复";LocalTime分支及toSqlString/combineArray同款门控同此语义
				// (详见SqlToyConstants.localDateTimeFormat处决策注释)
				if (SqlToyConstants.localDateTimeFormat != null
						&& !SqlToyConstants.localDateTimeFormat.equals("auto")) {
					timeStr = DateUtil.formatDate(paramValue, SqlToyConstants.localDateTimeFormat);
				} else {
					timeStr = DateUtil.formatDate(paramValue, "yyyy-MM-dd HH:mm:ss") + DateUtil.processNano(nanoValue);
				}
				if (timeStr.length() > 19) {
					dateType = 3;
				} else {
					dateType = 2;
				}
			} else {
				timeStr = DateUtil.formatDate(paramValue, "yyyy-MM-dd HH:mm:ss");
				dateType = 2;
			}
			valueStr = sign + timeStr + sign;
		} else if (paramValue instanceof LocalDate) {
			valueStr = sign + DateUtil.formatDate(paramValue, "yyyy-MM-dd") + sign;
			dateType = 1;
		} else if (paramValue instanceof LocalTime) {
			nanoValue = ((LocalTime) paramValue).getNano();
			if (nanoValue > 0) {
				if (SqlToyConstants.localTimeFormat != null && !SqlToyConstants.localTimeFormat.equals("auto")) {
					timeStr = DateUtil.formatDate(paramValue, SqlToyConstants.localTimeFormat);
				} else {
					timeStr = DateUtil.formatDate(paramValue, "HH:mm:ss") + DateUtil.processNano(nanoValue);
				}
				if (timeStr.length() > 8) {
					dateType = 5;
				} else {
					dateType = 4;
				}
			} else {
				timeStr = DateUtil.formatDate(paramValue, "HH:mm:ss");
				dateType = 4;
			}
			valueStr = sign + timeStr + sign;
		} else if (paramValue instanceof Time) {
			valueStr = sign + DateUtil.formatDate(paramValue, "HH:mm:ss") + sign;
			dateType = 4;
		} else if (paramValue instanceof Date) {
			valueStr = sign + DateUtil.formatDate(paramValue, "yyyy-MM-dd HH:mm:ss") + sign;
			dateType = 2;
		} else if (paramValue.getClass().isArray() && !(paramValue instanceof byte[])) {
			// update 2026-9-15 数组/IN参数的日期元素同样按比较位置包裹方言日期函数(与标量路径
			// 同款门控),保证IN条件日志SQL可copy到客户端直接执行(此前仅加单引号,oracle依赖
			// 会话NLS_DATE_FORMAT,默认NLS下报ORA-01861);addSingleQuotation=false时preSql传null不包裹
			// update 2026-11-21 标量比较符(=、!=等)位置的数组参数可按方言分派输出(见toArrayLogStr,
			// 仅日志拟合入口启用),保证日志SQL copy执行不产生假阳性并尽量呈现真实绑定形态;
			// in(、between等位置维持逗号串形态
			// update 2026-11-21 从instanceof Object[]放宽为isArray+convertArray装箱:原始类型数组
			// (int[]等)此前不匹配任何分支走""+paramValue输出"[I@.."乱码,现装箱后同数组路径
			// (装箱数组convertArray直通零开销);byte[]除外——其绑定语义为二进制(setBytes),
			// 数组化渲染会伪装成整数数组产生误导
			Object[] arrValues = CollectionUtil.convertArray(paramValue);
			if (arrayLogDispatch && addSingleQuotation && StringUtil.matches(preSql, SCALAR_COMPARE_PATTERN)) {
				valueStr = toArrayLogStr(arrValues, dbType);
			} else {
				valueStr = combineArray(arrValues, addSingleQuotation ? preSql : null, dbType);
			}
		} else if (paramValue instanceof Collection) {
			if (arrayLogDispatch && addSingleQuotation && StringUtil.matches(preSql, SCALAR_COMPARE_PATTERN)) {
				valueStr = toArrayLogStr(((Collection) paramValue).toArray(), dbType);
			} else {
				valueStr = combineArray(((Collection) paramValue).toArray(), addSingleQuotation ? preSql : null,
						dbType);
			}
		} else {
			valueStr = "" + paramValue;
		}
		// 增加单引号和日期类型
		if (dateType != -1 && addSingleQuotation) {
			return addDateFunction(valueStr, preSql, dateType, dbType);
		}
		return valueStr;
	}

	/**
	 * add 2025-04-01 sql日志日期、时间类型条件参数增加转日期函数输出
	 * 
	 * @param dateStr 带引号的日期时间字符串
	 * @param preSql  参数前面的sql片段，用于判断是否为条件比较位置
	 * @param type    日期类型：1日期、2日期时间、3时间戳、4时间、5毫秒时间
	 * @param dbType  数据库方言
	 * @return 包裹数据库转日期函数后的字符串，前置片段非比较条件或方言无对应函数时原样返回
	 */
	private static String addDateFunction(String dateStr, String preSql, int type, int dbType) {
		// 前置sql片段不以<,=,<,between,and 作为结尾则不增加函数
		if (!StringUtil.matches(preSql, COMPARE_PATTERN)) {
			return dateStr;
		}
		int dateLength = dateStr.length() - 2;
		// update 2026-9-8 oceanbase移出oracle分支:ob主流为mysql模式,实测TO_DATE不存在
		// ("FUNCTION TO_DATE does not exist"),应走mysql系STR_TO_DATE;oracle与dm拆分time形态:
		// 实测oracle无独立TIME类型(CAST(as TIME)报ORA-00932),dm支持CAST(as TIME)且结果正确
		if (dbType == DBType.ORACLE || dbType == DBType.ORACLE11 || dbType == DBType.DM) {
			// day
			if (type == 1) {
				return "TO_DATE(" + dateStr + ",'YYYY-MM-DD')";
			}
			// datetime
			if (type == 2) {
				return "TO_DATE(" + dateStr + ",'YYYY-MM-DD HH24:MI:SS')";
			}
			// timestamp
			if (type == 3) {
				if (dateLength > 23) {
					return "TO_TIMESTAMP(" + dateStr + ",'YYYY-MM-DD HH24:MI:SS.FF')";
				} else {
					return "TO_TIMESTAMP(" + dateStr + ",'YYYY-MM-DD HH24:MI:SS.FF3')";
				}
			}
			// time:dm有独立TIME类型,CAST(as TIME)实测正确输出时间部分;oracle无TIME类型
			// (实测CAST(as TIME)报ORA-00932),以TO_DATE(补当月首日时间部分)作为日志可执行
			// 形态的近似输出,LocalTime与DATE/TIMESTAMP列比较的精确语义以驱动参数绑定为准
			if (type == 4 || type == 5) {
				// update 2026-9-15 type5(带小数秒)改TO_TIMESTAMP:TO_DATE不支持FF格式符
				// (oracle报ORA-01821),且原dateLength==12的毫秒形态落入'HH24:MI:SS'格式会因
				// 输入多出小数尾巴报ORA-01830;FF接受1-9位小数无需再按长度区分;dm兼容oracle
				// 其TO_DATE带FF同此问题,改TO_TIMESTAMP后外层CAST(as TIME)保持
				if (type == 5) {
					if (dbType == DBType.DM) {
						return "CAST(TO_TIMESTAMP(" + dateStr + ",'HH24:MI:SS.FF') as TIME)";
					}
					return "TO_TIMESTAMP(" + dateStr + ",'HH24:MI:SS.FF')";
				}
				if (dbType == DBType.DM) {
					return "CAST(TO_DATE(" + dateStr + ",'HH24:MI:SS') as TIME)";
				}
				return "TO_DATE(" + dateStr + ",'HH24:MI:SS')";
			}
		}
		if (dbType == DBType.SQLSERVER) {
			// day
			if (type == 1) {
				return "CONVERT(date," + dateStr + ")";
			}
			// datetime
			if (type == 2) {
				return "CONVERT(datetime," + dateStr + ")";
			}
			// timestamp
			if (type == 3) {
				return "CONVERT(datetime2," + dateStr + ")";
			}
			// time
			if (type == 4) {
				return "CONVERT(time," + dateStr + ")";
			}
			// 毫秒time
			if (type == 5) {
				return "CONVERT(time(3)," + dateStr + ")";
			}
		}
		// update 2026-9-8 mysql和tidb;oceanbase主流为mysql模式纳入本分支(实测STR_TO_DATE可用,
		// 而TO_DATE报"FUNCTION TO_DATE does not exist")
		if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.TIDB || dbType == DBType.DORIS
				|| dbType == DBType.STARROCKS || dbType == DBType.OCEANBASE) {
			// day
			if (type == 1) {
				return "STR_TO_DATE(" + dateStr + ",'%Y-%m-%d')";
			}
			// datetime
			if (type == 2) {
				return "STR_TO_DATE(" + dateStr + ",'%Y-%m-%d %H:%i:%s')";
			}
			// timestamp
			if (type == 3) {
				return "STR_TO_DATE(" + dateStr + ",'%Y-%m-%d %H:%i:%s.%f')";
			}
			// time
			if (type == 4) {
				return "STR_TO_DATE(" + dateStr + ",'%H:%i:%s')";
			}
			// 毫秒time
			if (type == 5) {
				return "STR_TO_DATE(" + dateStr + ",'%H:%i:%s.%f')";
			}
		}
		// update 2026-10-12 postgresql系列
		// 补HIGHGO(PG系全形态真库实测:TO_DATE/TO_TIMESTAMP(含.MS/.US)
		// 与::TIME均可用;::TIME带小数被引擎截到整秒,日志形态可接受)
		if (dbType == DBType.POSTGRESQL || dbType == DBType.POSTGRESQL14 || dbType == DBType.GAUSSDB
				|| dbType == DBType.STARDB || dbType == DBType.OPENGAUSS || dbType == DBType.MOGDB
				|| dbType == DBType.OSCAR || dbType == DBType.VASTBASE || dbType == DBType.HIGHGO) {
			// day
			if (type == 1) {
				return "TO_DATE(" + dateStr + ",'YYYY-MM-DD')";
			}
			// datetime
			if (type == 2) {
				return "TO_TIMESTAMP(" + dateStr + ",'YYYY-MM-DD HH24:MI:SS')";
			}
			// timestamp
			if (type == 3) {
				if (dateLength > 23) {
					return "TO_TIMESTAMP(" + dateStr + ",'YYYY-MM-DD HH24:MI:SS.US')";
				} else {
					return "TO_TIMESTAMP(" + dateStr + ",'YYYY-MM-DD HH24:MI:SS.MS')";
				}
			}
			// time
			if (type == 4) {
				return "" + dateStr + "::TIME";
			}
			// 毫秒time
			if (type == 5) {
				return "" + dateStr + "::TIME";
			}
		}
		if (dbType == DBType.KINGBASE) {
			// day
			if (type == 1) {
				return "TO_DATE(" + dateStr + ",'YYYY-MM-DD')";
			}
			// update 2026-9-15 datetime
			// 改TO_TIMESTAMP:KES的PG兼容模式下to_date返回纯DATE会静默截断
			// 时间部分(日志SQL可执行但比较结果错误),TO_TIMESTAMP在PG/oracle两种模式下均保留时间
			if (type == 2) {
				return "TO_TIMESTAMP(" + dateStr + ",'YYYY-MM-DD HH24:MI:SS')";
			}
			// timestamp
			if (type == 3) {
				if (dateLength > 23) {
					return "TO_TIMESTAMP(" + dateStr + ",'YYYY-MM-DD HH24:MI:SS.US')";
				} else {
					return "TO_TIMESTAMP(" + dateStr + ",'YYYY-MM-DD HH24:MI:SS.MS')";
				}
			}
			// update 2026-9-15 time/毫秒time
			// 原TIME(TO_TIMESTAMP(纯时间串,'YYYY-MM-DD HH24:MI:SS...'))格式与
			// 输入不匹配必报错(PG模式报invalid value for MM,oracle模式报ORA-01861同类),KES为
			// PG内核,改与PG分支同款::TIME cast(小数秒由内核自动截断到微秒,无需按长度区分)
			if (type == 4 || type == 5) {
				return "" + dateStr + "::TIME";
			}
		}
		// clickhouse
		if (dbType == DBType.CLICKHOUSE) {
			// day
			if (type == 1) {
				return "toDate(" + dateStr + ")";
			}
			// datetime
			if (type == 2) {
				return "toDateTime(" + dateStr + ")";
			}
			// timestamp
			if (type == 3) {
				if (dateLength > 23) {
					return "toDateTime64(" + dateStr + ",6)";
				} else {
					return "toDateTime64(" + dateStr + ",3)";
				}
			}
			// update 2026-9-15 time/毫秒time
			// 原formatDateTime(toDateTime(纯时间串))中CH无法解析纯时间串
			// (报Cannot parse datetime),且CH无TIME类型,formatDateTime产出的仍是同一字符串
			// 属无意义包装,直接返回裸串(字符串比较是CH时间值的唯一可行形态)
			if (type == 4 || type == 5) {
				return dateStr;
			}
		}
		// db2
		if (dbType == DBType.DB2) {
			// day
			if (type == 1) {
				return "TO_DATE(" + dateStr + ",'YYYY-MM-DD')";
			}
			// datetime
			if (type == 2) {
				return "TO_DATE(" + dateStr + ",'YYYY-MM-DD HH24:MI:SS')";
			}
			// timestamp
			if (type == 3) {
				if (dateLength > 23) {
					return "TO_TIMESTAMP(" + dateStr + ",'YYYY-MM-DD HH24:MI:SS.FF')";
				} else {
					return "TO_TIMESTAMP(" + dateStr + ",'YYYY-MM-DD HH24:MI:SS.FF3')";
				}
			}
			// update 2026-9-15 time
			// 原'YYYY-MM-DD HH24:MI:SS'格式与纯时间串输入不匹配(误复制自
			// type2分支),改为与type5一致的纯时间格式
			if (type == 4) {
				return "TIME(TO_TIMESTAMP(" + dateStr + ",'HH24:MI:SS'))";
			}
			// 毫秒time
			if (type == 5) {
				if (dateLength > 12) {
					return "TIME(TO_TIMESTAMP(" + dateStr + ",'HH24:MI:SS.FF'))";
				} else {
					return "TIME(TO_TIMESTAMP(" + dateStr + ",'HH24:MI:SS.FF3'))";
				}
			}
		}
		// update 2026-9-15 增加hana分支(此前落裸串兜底,与hana已在insert/update等环节
		// 专门分派的支持程度不匹配):统一用CAST+ISO字符串形态,不依赖TO_DATE/TO_TIMESTAMP
		// 格式符的方言差异;hana的TIMESTAMP最高精度7位(100ns),9位纳秒输入截断到6位小数
		// 保证可解析;TIME类型无小数秒,type5截断到整秒(日志可执行形态,真实精度以驱动绑定为准)
		if (dbType == DBType.HANA) {
			// day
			if (type == 1) {
				return "CAST(" + dateStr + " AS DATE)";
			}
			// datetime
			if (type == 2) {
				return "CAST(" + dateStr + " AS TIMESTAMP)";
			}
			// timestamp(小数超6位截断:dateStr形如'yyyy-MM-dd HH:mm:ss.fffffffff',
			// substring(0,27)保留引号+19位日期时间+小数点+6位小数,再补尾引号)
			if (type == 3) {
				if (dateLength > 26) {
					return "CAST(" + dateStr.substring(0, 27) + "' AS TIMESTAMP)";
				}
				return "CAST(" + dateStr + " AS TIMESTAMP)";
			}
			// time
			if (type == 4) {
				return "CAST(" + dateStr + " AS TIME)";
			}
			// 毫秒time(hana的TIME无小数秒,substring(0,9)保留引号+HH:mm:ss再补尾引号)
			if (type == 5) {
				return "CAST(" + dateStr.substring(0, 9) + "' AS TIME)";
			}
		}
		// update 2026-10-12 补H2(2.x无TO_DATE函数,真库实测报Function not found;
		// CAST族形态可用,与hana同构)
		if (dbType == DBType.H2) {
			if (type == 1) {
				return "CAST(" + dateStr + " AS DATE)";
			}
			if (type == 2 || type == 3) {
				return "CAST(" + dateStr + " AS TIMESTAMP)";
			}
			if (type == 4 || type == 5) {
				return "CAST(" + dateStr + " AS TIME)";
			}
		}
		// update 2026-10-12 补SQLITE(date/datetime/time修饰函数,真库实测可用)
		if (dbType == DBType.SQLITE) {
			if (type == 1) {
				return "date(" + dateStr + ")";
			}
			if (type == 2 || type == 3) {
				return "datetime(" + dateStr + ")";
			}
			if (type == 4 || type == 5) {
				return "time(" + dateStr + ")";
			}
		}
		return dateStr;
	}

	/**
	 * 组合in参数
	 *
	 * @param array 参数值数组，null或空返回"null"
	 * @return 逗号连接的参数串(字符和日期时间类型加单引号，支持枚举)，可直接拼入in子句
	 */
	public static String combineArray(Object[] array) {
		return combineArray(array, null, -1);
	}

	/**
	 * update 2026-9-15 组合in参数(支持日期函数包裹):preSql非null时日期元素经addDateFunction
	 * 按比较位置包裹方言日期函数(如oracle产出TO_DATE('2020-01-01','YYYY-MM-DD')),规避IN列表
	 * 裸串在oracle等库依赖会话NLS_DATE_FORMAT导致copy到客户端报ORA-01861的问题;
	 * preSql为null保持原裸引号串形态(旧签名委托及非日志场景)
	 *
	 * @param array  参数值数组，null或空返回"null"
	 * @param preSql 参数前面的sql片段(用于判断是否为条件比较位置)，null不包裹
	 * @param dbType 数据库方言
	 * @return 逗号连接的参数串(字符和日期时间类型加单引号，支持枚举)，可直接拼入in子句
	 */
	public static String combineArray(Object[] array, String preSql, int dbType) {
		if (array == null || array.length == 0) {
			return "null";
		}
		StringBuilder result = new StringBuilder();
		Object value;
		int nanoValue;
		String timeStr;
		// 日期元素类型(与toSqlLogStr同约定:1日期、2日期时间、3时间戳、4时间、5毫秒时间),-1非日期
		int dateType;
		for (int i = 0; i < array.length; i++) {
			if (i > 0) {
				result.append(",");
			}
			value = array[i];
			dateType = -1;
			timeStr = null;
			if (value == null) {
				result.append("null");
			} else {
				// 支持枚举类型
				if (value instanceof Enum) {
					value = BeanUtil.getEnumValue(value);
				}
				if (value instanceof CharSequence) {
					result.append("'" + value + "'");
				} else if (value instanceof Timestamp) {
					timeStr = DateUtil.formatDate(value, "yyyy-MM-dd HH:mm:ss.SSS");
					dateType = 3;
				} else if (value instanceof LocalDateTime) {
					nanoValue = ((LocalDateTime) value).getNano();
					if (nanoValue > 0) {
						if (SqlToyConstants.localDateTimeFormat != null
								&& !SqlToyConstants.localDateTimeFormat.equals("auto")) {
							timeStr = DateUtil.formatDate(value, SqlToyConstants.localDateTimeFormat);
						} else {
							timeStr = DateUtil.formatDate(value, "yyyy-MM-dd HH:mm:ss")
									+ DateUtil.processNano(nanoValue);
						}
						dateType = (timeStr.length() > 19) ? 3 : 2;
					} else {
						timeStr = DateUtil.formatDate(value, "yyyy-MM-dd HH:mm:ss");
						dateType = 2;
					}
				} else if (value instanceof LocalDate) {
					timeStr = DateUtil.formatDate(value, "yyyy-MM-dd");
					dateType = 1;
				} else if (value instanceof LocalTime) {
					nanoValue = ((LocalTime) value).getNano();
					if (nanoValue > 0) {
						if (SqlToyConstants.localTimeFormat != null
								&& !SqlToyConstants.localTimeFormat.equals("auto")) {
							timeStr = DateUtil.formatDate(value, SqlToyConstants.localTimeFormat);
						} else {
							timeStr = DateUtil.formatDate(value, "HH:mm:ss") + DateUtil.processNano(nanoValue);
						}
						dateType = (timeStr.length() > 8) ? 5 : 4;
					} else {
						timeStr = DateUtil.formatDate(value, "HH:mm:ss");
						dateType = 4;
					}
				} else if (value instanceof Time) {
					timeStr = DateUtil.formatDate(value, "HH:mm:ss");
					dateType = 4;
				} else if (value instanceof Date) {
					timeStr = DateUtil.formatDate(value, "yyyy-MM-dd HH:mm:ss");
					dateType = 2;
				} else {
					result.append("" + value);
				}
				// 日期元素统一收尾:加单引号,preSql非null时按比较位置包裹方言日期函数
				if (dateType != -1) {
					timeStr = "'" + timeStr + "'";
					if (preSql != null) {
						timeStr = addDateFunction(timeStr, preSql, dateType, dbType);
					}
					result.append(timeStr);
				}
			}
		}
		return result.toString();
	}

	/**
	 * update 2026-11-21 标量比较符位置的数组/集合参数按方言输出日志形态(2026-11-21晚按
	 * pg18/openGauss5/highgo/kingbase/vastbase/mysql9/clickhouse/h2/oracle23/dm8/
	 * sqlserver2025/db2真库实测结论修订),目标:日志SQL copy到客户端执行不产生"日志能查出
	 * 结果而程序无结果/报错"的假阳性(旧版单元素数组输出='a'最典型),并尽可能呈现参数的 真实绑定形态:
	 * <li>原生数组方言输出数组字面量:clickhouse输出['a','b'](实测驱动原生绑定,日志与
	 * 程序双向一致);h2输出ARRAY['a','b'](实测setObject(Object[])原生映射,双向一致);
	 * PG系(pg/greenplum/openGauss系/金仓/瀚高)输出ARRAY[..],元素类型随值自适应(字符串
	 * 定型text[]、数值定型数值数组,实测text[]/int[]列直接copy执行且命中)——注意pg系
	 * 程序侧绑定路径在数组列上普遍报错(裸数组toString报malformed array literal/ missing dimension
	 * value,集合路径createArrayOf硬编码VARCHAR仅varchar[]列成功,
	 * pg数组等值比较无跨元素类型隐式转换),故此处按"语义正确的数组字面量"输出而非模拟 错误绑定,varchar[]列需自行补::varchar[]
	 * cast</li>
	 * <li>无原生数组语义的方言输出"绑定形态揭示"串:驱动setObject将数组Java序列化成
	 * ACED0005..二进制bytes绑定,按各库二进制字面量语法呈现序列化流头ACED0005并附
	 * array注释保留原始值:mysql系X'ACED0005'(实测列上copy执行与程序报同一字符集
	 * 转换错,X''仅接受十六进制不接受省略号);oracle/dm用HEXTORAW('ACED0005')(实测
	 * 合法且恒0行);sqlserver用0xACED0005(实测合法且恒0行);db2用BX'ACED0005'(实测
	 * 语法合法,列比较报-401类型不可比较,程序绑定报-4228/-4461,双报错无假阳性);
	 * hana用TO_VARBINARY('ACED0005')(实测驱动绑定静默0行、copy执行同为0行,双向一致);
	 * 其余未实测方言(oscar等)用null形态,copy恒0行且不引入语法风险</li>
	 *
	 * @param array  参数值数组
	 * @param dbType 数据库方言
	 * @return 原生数组方言返回数组字面量,其余返回各库二进制字面量/null加array注释的揭示形态
	 */
	private static String toArrayLogStr(Object[] array, int dbType) {
		// update 2026-11-21 空数组/全null与绑定侧口径对齐(SqlUtil.processParam定型规则):
		// 组件为Object(含Collection.toArray)且无非null元素时绑定侧置SQL NULL,日志同输出null揭示形态;
		// 定型空数组绑定{}/[],日志输出空数组字面量。此前combineArray(empty)返回"null"使日志产出
		// ARRAY[null](1元素null数组),H2/kingbase真库copy执行与空数组绑定0命中不一致(假阳性)
		if (array.getClass().getComponentType() == Object.class) {
			boolean hasValue = false;
			for (Object value : array) {
				if (value != null) {
					hasValue = true;
					break;
				}
			}
			if (!hasValue) {
				return "null /*array:" + (array.length == 0 ? "[]" : "null") + "*/";
			}
		}
		if (array.length == 0) {
			if (dbType == DBType.CLICKHOUSE) {
				return "[]";
			}
			if (isArrayLiteralDialect(dbType)) {
				// pg系ARRAY[]无法推断元素类型,用'{}'由目标列强转;h2支持ARRAY[]空构造器
				return (dbType == DBType.H2) ? "ARRAY[]" : "'{}'";
			}
		}
		String csv = (array.length == 0) ? "[]" : combineArray(array);
		// clickhouse原生数组字面量为['a','b']形态(单引号元素与combineArray一致)
		if (dbType == DBType.CLICKHOUSE) {
			return "[" + csv + "]";
		}
		if (isArrayLiteralDialect(dbType)) {
			return "ARRAY[" + csv + "]";
		}
		// 注释内元素值含*/会提前截断注释(@loop宏将本输出拼入真实sql时破坏语法),插入空格消解
		String comment = " /*array:" + csv.replace("*/", "* /") + "*/";
		// mysql系二进制字面量X'..':仅接受十六进制位,8位hex即Java序列化流头ACED0005
		if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.TIDB || dbType == DBType.DORIS
				|| dbType == DBType.STARROCKS || dbType == DBType.OCEANBASE) {
			return "X'ACED0005'" + comment;
		}
		// oracle/dm实测HEXTORAW('ACED0005')合法且恒0行
		if (dbType == DBType.ORACLE || dbType == DBType.ORACLE11 || dbType == DBType.DM) {
			return "HEXTORAW('ACED0005')" + comment;
		}
		// sqlserver实测0x十六进制字面量合法且恒0行
		if (dbType == DBType.SQLSERVER) {
			return "0xACED0005" + comment;
		}
		// db2二进制串常量BX'..'(实测语法合法,varchar列比较报SQLCODE=-401类型不可比较,
		// 程序绑定报-4228/-4461,双双报错无假阳性)
		if (dbType == DBType.DB2) {
			return "BX'ACED0005'" + comment;
		}
		// hana实测:驱动绑定数组不报错、比较静默0行(唯一"静默0行"方言),TO_VARBINARY('ACED0005')
		// 语法合法且copy执行同为0行,双向一致
		if (dbType == DBType.HANA) {
			return "TO_VARBINARY('ACED0005')" + comment;
		}
		// oscar等数组能力未实测的方言:null形态copy恒0行,不赌语法
		return "null" + comment;
	}

	/**
	 * update 2026-11-21 判断是否ARRAY[..]字面量方言:postgresql/greenplum、openGauss系
	 * (gaussdb/mogdb/stardb/vastbase)及金仓、瀚高均为pg内核系,ARRAY[..]为合法字面量;
	 * h2的setObject(Object[])亦原生映射数组类型(实测日志与程序双向一致)
	 * <li>不纳入的方言及实测原因:oracle绑定报ORA-17004(列类型无效)/ORA-17059(需
	 * ArrayDescriptor绑定具名VARRAY类型,类型名用户自定义,日志无法拟合);dm报不支持该
	 * 数据类型;sqlserver报"不支持从UNKNOWN到OTHER/ARRAY的转换"(无数组类型,正路为 TVP表值参数);db2数组仅SQL
	 * PL内使用;hana的ARRAY()构造器仅SQLScript语法不可 内联;oscar数组能力未证实——均走各库二进制字面量/null揭示形态</li>
	 *
	 * @param dbType 数据库方言
	 * @return true表示按ARRAY[..]字面量输出
	 */
	private static boolean isArrayLiteralDialect(int dbType) {
		return dbType == DBType.POSTGRESQL || dbType == DBType.POSTGRESQL14 || dbType == DBType.GAUSSDB
				|| dbType == DBType.OPENGAUSS || dbType == DBType.STARDB || dbType == DBType.VASTBASE
				|| dbType == DBType.MOGDB || dbType == DBType.HIGHGO || dbType == DBType.KINGBASE
				|| dbType == DBType.H2;
	}

	/**
	 * merge into sql特定数据库下需要补充;符号(sql加工成SqlToyConfig 时统一清理掉了分号)
	 * 
	 * @param sql    sql语句
	 * @param dbType 数据库类型，参见DataSourceUtils.DBType
	 * @return 按数据库方言调整分号后的sql语句，非merge into语句原样返回
	 */
	public static String adjustMergeIntoSql(String sql, Integer dbType) {
		String sqlTrimLow = sql.toLowerCase(Locale.ROOT).trim();
		// 非merge into 不做任何处理
		if (!StringUtil.matches(sqlTrimLow, MERGE_INTO_PATTERN)) {
			return sql;
		}
		boolean isBranchEnd = sqlTrimLow.endsWith(";");
		// sqlserver merge into 要以;结尾
		if (dbType == DBType.SQLSERVER && !isBranchEnd) {
			return sql.concat(";");
		}
		// 其他数据库merge into 以;结尾则需要剔除分号
		if (isBranchEnd && dbType != DBType.SQLSERVER) {
			return sql.substring(0, sql.lastIndexOf(";"));
		}
		return sql;
	}

	/**
	 * <p>
	 * 主要用于分页场景(极端特殊情况自定义count-sql):
	 * <li>1、获取select 对称的from位置;</li>
	 * <li>2、判断是否复杂查询(分页是否select count(1) from (sql))，获取from 对称的where的位置</li>
	 * <li>非分页:sqlserver 锁查询，提取from位置,此场景sql简单,不会产生问题</li>
	 * </p>
	 * <p>
	 * 字面量内容不参与判定:先将'...'字面量内部掩为等长空白再分析,
	 * 规避字面量内的from/select/where以及'('、')'等字符干扰关键词定位与括号配对 (掩码串与原串等长,返回位置可直接用于原串截取)
	 * </p>
	 * 
	 * @param sql        sql语句
	 * @param startRegex 起始关键词正则表达式，如select
	 * @param endRegex   结束关键词正则表达式，如from
	 * @param startIndex 起始查找位置
	 * @return 与startRegex对称匹配的endRegex位置，未找到返回-1
	 */
	public static int getSymMarkIndexExcludeKeyWords(String sql, String startRegex, String endRegex, int startIndex) {
		String sqlLow = SqlConfigParseUtils.maskLiterals(sql.toLowerCase(Locale.ROOT), false);
		int startRegexIndex = StringUtil.matchIndex(sqlLow, startRegex, startIndex)[0];
		int endRegIndex = StringUtil.getSymMarkMatchIndex(startRegex, endRegex, sqlLow, startIndex);
		// 就一个endPattern直接返回
		if (endRegIndex > 0
				&& StringUtil.matchCnt(startIndex == 0 ? sqlLow : sqlLow.substring(startIndex), endRegex) == 1) {
			return endRegIndex;
		}
		String startMark = "(", endMark = ")";
		int startBreaket = sqlLow.indexOf(startMark, startRegexIndex);
		// 在select 和from之间有()符号，要排除select (day from()) from 场景
		if (startBreaket < endRegIndex && startBreaket > 0) {
			// 删除所有对称的括号中的内容
			int start = startBreaket;
			int symMarkEnd;
			String tail;
			while (start != -1) {
				symMarkEnd = StringUtil.getSymMarkIndex(startMark, endMark, sqlLow, start);
				if (symMarkEnd != -1) {
					tail = sqlLow.substring(symMarkEnd);
					// 替换掉对称()中的select、from、where为等长字符，避免找select 对称的from位置形成干扰
					sqlLow = sqlLow.substring(0, start) + sqlLow.substring(start, symMarkEnd).replace("from", "AAAA")
							.replace("select", "AAAAAA").replace("where", "AAAAA") + tail;
					// 后续sql中没有endPattern则停止处理
					if (!StringUtil.matches(tail, endRegex)) {
						break;
					}
					start = sqlLow.indexOf(startMark, symMarkEnd);
				} else {
					break;
				}
			}
			int lastEndRegIndex = StringUtil.getSymMarkMatchIndex(startRegex, endRegex, sqlLow, startIndex);
			if (lastEndRegIndex == -1) {
				return endRegIndex;
			}
			return lastEndRegIndex;
		}
		return endRegIndex;
	}

	/**
	 * 统一将sql中@fast的位置标识注释符号转化为@fast，目的是便于sql调试
	 * 
	 * @param sql 含@fast_start/@fast_end注释标记的sql语句
	 * @return 标记还原为@fast后的sql语句，无标记时原样返回
	 */
	public static String uniformFastMarks(String sql) {
		int startRegexIndex = 0;
		int endRegexIndex = 0;
		int fastStart = -1;
		int fastEnd = -1;
		int startRegexLength = FAST_START_REGEXS.length;
		int endRegexLength = FAST_END_REGEXS.length;
		while (startRegexIndex < startRegexLength) {
			fastStart = StringUtil.matchIndex(sql, FAST_START_PATTERNS[startRegexIndex]);
			if (fastStart >= 0) {
				break;
			}
			startRegexIndex++;
		}
		if (fastStart == -1) {
			return sql;
		}
		while (endRegexIndex < endRegexLength) {
			fastEnd = StringUtil.matchIndex(sql, FAST_END_PATTERNS[endRegexIndex]);
			if (fastEnd > 0) {
				break;
			}
			endRegexIndex++;
		}
		// update 2025-2-5 支持只有-- @fast_start标记场景
		if (fastEnd == -1) {
			return FAST_START_PATTERNS[startRegexIndex].matcher(sql).replaceFirst("@fast");
		}
		if (fastEnd > fastStart) {
			String startReplaced = FAST_START_PATTERNS[startRegexIndex].matcher(sql).replaceFirst("@fast");
			return FAST_END_PATTERNS[endRegexIndex].matcher(startReplaced).replaceFirst(" ");
		}
		return sql;
	}

	/**
	 * 校验参数是否存在sql注入(即sql片段)
	 * 
	 * @param sqlInjectionLevel 注入校验级别，决定采用何种匹配策略
	 * @param paramValue        待校验的参数值，支持字符串、字符串数组和集合类型
	 * @throws IllegalArgumentException
	 */
	public static boolean isSqlInjection(SqlInjectionLevel sqlInjectionLevel, Object paramValue) {
		List<String> matchValues = toList(paramValue);
		if (matchValues == null || matchValues.isEmpty()) {
			return false;
		}
		Pattern[] patterns = null;
		// 是否取反
		boolean isNegate = false;
		// 一个单词
		if (sqlInjectionLevel.equals(SqlInjectionLevel.STRICT_WORD)) {
			patterns = new Pattern[] { STRICT_WORD };
			isNegate = true;
		} else if (sqlInjectionLevel.equals(SqlInjectionLevel.RELAXED_WORD)) {
			patterns = new Pattern[] { RELAXED_WORD };
			isNegate = true;
		} else if (sqlInjectionLevel.equals(SqlInjectionLevel.SQL_KEYWORD)) {
			patterns = sqlInjectionKeyWords;
			isNegate = false;
		}
		boolean isInjection = false;
		if (patterns != null) {
			for (Pattern pattern : patterns) {
				for (String paramStr : matchValues) {
					// 空值本身不构成注入:STRICT_WORD/RELAXED_WORD是白名单取反,不能把空串/空白串误判为注入
					if (StringUtil.isBlank(paramStr)) {
						continue;
					}
					isInjection = isNegate ? !StringUtil.matches(paramStr, pattern)
							: StringUtil.matches(paramStr, pattern);
					if (isInjection) {
						break;
					}
				}
				if (isInjection) {
					break;
				}
			}
		}
		return isInjection;
	}

	/**
	 * sql注入校验的参数，将字符类型的转成List<String>供统一处理，非字符类型返回空集合(无需验证)
	 * 
	 * @param paramValue 待处理的参数值，支持String、String[]和全为字符串的Iterable
	 * @return 字符串值组成的List，混合类型集合从首个非字符串处截断，非字符类型返回空List
	 */
	private static List<String> toList(Object paramValue) {
		List<String> result = new ArrayList<>();
		if (paramValue instanceof String) {
			result.add(paramValue.toString());
			return result;
		} else if (paramValue instanceof String[]) {
			String[] paramsStr = (String[]) paramValue;
			for (String param : paramsStr) {
				result.add(param);
			}
		} else if (paramValue instanceof Iterable) {
			Iterator iter = ((Iterable) paramValue).iterator();
			Object iterValue;
			boolean isStr = false;
			while (iter.hasNext()) {
				iterValue = iter.next();
				if (isStr) {
					result.add(iterValue == null ? null : iterValue.toString());
				} else if (iterValue != null) {
					if (!(iterValue instanceof String)) {
						break;
					} else {
						isStr = true;
						result.add(iterValue.toString());
					}
				}
			}
		}
		return result;
	}

	/**
	 * 替换 SQL 中的 ${xxx}或 ${:xxx} 为 @value(:xxx)
	 * 
	 * @param originalSql 原始 SQL
	 * @return 替换后的 SQL
	 */
	public static String replaceEmbedSqlParams(String originalSql) {
		if (originalSql == null || originalSql.isEmpty()) {
			return originalSql;
		}
		// ${paramName} 或${:paramName} 匹配
		Matcher matcher = SqlToyConstants.EMBED_NAMED_PATTERN.matcher(originalSql);
		StringBuffer sb = new StringBuffer();
		String paramName;
		while (matcher.find()) {
			paramName = matcher.group();
			paramName = paramName.substring(2, paramName.length() - 1).trim();
			// 替换成 @value(:参数名)
			matcher.appendReplacement(sb,
					paramName.startsWith(":") ? "@value(" + paramName + ")" : "@value(:" + paramName + ")");
		}
		matcher.appendTail(sb);
		return sb.toString();
	}

	/**
	 * 转义LIKE查询值中的特殊字符,避免用户输入的_和%被数据库当作通配符 PreparedStatement参数值必须使用\转义(配合ESCAPE
	 * '\'子句),
	 * 
	 * @param value         原始值
	 * @param dbType        数据库类型(保留用于向后兼容,所有数据库统一使用\转义)
	 * @param escapePercent 是否转义%符号(true:将%作为字面量转义;false:保留%作为通配符)
	 * @return 转义后的值(统一使用\转义,需配合ESCAPE '\'子句使用)
	 */
	public static String escapeLikeValue(String value, int dbType, boolean escapePercent) {
		if (value == null || value.isEmpty()) {
			return value;
		}
		// update 2026-9-6 实测sqlserver的LIKE中方括号是字符类通配符([abc]匹配单字符a/b/c),
		// 需转义为字面量(ESCAPE'\'子句下\[即字面量[);其他库[为普通字符不转义
		boolean escapeBracket = (dbType == DBType.SQLSERVER);
		// 先去除已有转义,确保多次调用幂等,避免二次转义
		// 用占位符保护\\避免与\_、\%产生交叉干扰
		String result = value.replace("\\\\", "\u0000").replace("\\_", "_");
		if (escapeBracket) {
			result = result.replace("\\[", "[");
		}
		if (escapePercent) {
			result = result.replace("\\%", "%");
		} else {
			// escapePercent=false时保护已转义的\%,避免被后续\\转义步骤破坏
			result = result.replace("\\%", "\u0001");
		}
		result = result.replace("\u0000", "\\");
		// 重新转义
		result = result.replace("\\", "\\\\").replace("_", "\\_");
		if (escapeBracket) {
			result = result.replace("[", "\\[");
		}
		if (escapePercent) {
			result = result.replace("%", "\\%");
		} else {
			result = result.replace("\u0001", "\\%");
		}
		return result;
	}

	/**
	 * update 2026-11-13 原始LIKE值单遍转义(不先剥离已有转义): 供新的&lt;like
	 * escape-mode="raw"&gt;使用,正确区分"用户原始反斜杠"和"已转义值";
	 * 旧escapeLikeValue保留其幂等语义,供legacy场景使用。 转义顺序:反斜杠→下划线→百分号(受escapePercent控制)→SQL
	 * Server方括号。
	 *
	 * @param value         原始值
	 * @param dbType        数据库类型
	 * @param escapePercent true时将%作为字面量转义,false时保留%作为通配符
	 * @return 单遍转义后的LIKE pattern值
	 */
	public static String escapeLikeValueRaw(String value, int dbType, boolean escapePercent) {
		if (value == null || value.isEmpty()) {
			return value;
		}
		boolean escapeBracket = (dbType == DBType.SQLSERVER);
		StringBuilder result = new StringBuilder(value.length() + 8);
		char c;
		for (int i = 0, n = value.length(); i < n; i++) {
			c = value.charAt(i);
			if (c == '\\') {
				result.append("\\\\");
			} else if (c == '_') {
				result.append("\\_");
			} else if (c == '%') {
				if (escapePercent) {
					result.append("\\%");
				} else {
					result.append('%');
				}
			} else if (c == '[' && escapeBracket) {
				result.append("\\[");
			} else {
				result.append(c);
			}
		}
		return result.toString();
	}
}
