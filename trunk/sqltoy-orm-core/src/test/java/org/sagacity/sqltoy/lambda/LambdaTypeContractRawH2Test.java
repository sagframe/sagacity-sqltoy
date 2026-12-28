package org.sagacity.sqltoy.lambda;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.math.BigDecimal;
import java.sql.Blob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.lambda.join.JoinCol;
import org.sagacity.sqltoy.lambda.toolkit.ValueFilter;

/**
 * @description lambda类型校验↔绑定层契约矩阵 + raw SQL逃逸口不变量统一性系统化测试。
 *              <p>
 *              方法论(先读后写得出的关键事实):
 *              <li>where条件参数绑定走DialectUtils.findBySql/updateFetchBySql,paramsType=null→jdbcType=OTHER,
 *              按值Java类型分派,字段JDBC类型不下发;类型特化转换分支(String→BOOLEAN setBoolean、
 *              Integer→VARCHAR setString、String→DATE解析等)只在SET/insert带类型绑定时触发
 *              (SqlToyDaoSupport.updateByQuery对直接set字段按FieldMeta.getType()传类型)。</li>
 *              <li>因此"绑定层支持X→Y"的确定性执行证明走SET路径(set+typeCheck(false)+读回);
 *              where路径typeCheck(false)仅对参数侧隐式转换安全的组合做执行断言(String→数值/日期列),
 *              列侧转换组合(数值/布尔/时间→VARCHAR列)在H2混合数据下会逐行转换报错,不做硬断言,标注需真库复核。</li>
 *              <li>raw四入口(inSql/having/last/JoinCol.raw)统一复用LambdaUtils.rejectInternalParamPlaceholder,
 *              condition=true时行为一致;condition=false时inSql/having/last均跳过守卫(已修复统一),JoinCol.raw工厂期恒守卫。</li>
 *              <p>
 *              已证实的校验/绑定脱节缺口(绑定层支持、默认typeCheck拒绝,SET路径执行级证明):
 *              String→BOOLEAN、数值(Integer/Long/BigDecimal/Double)→VARCHAR、Boolean→VARCHAR、
 *              Boolean→INTEGER、Temporal→VARCHAR、String→INTEGER/BIGINT/DECIMAL、String→DATE/TIMESTAMP、
 *              带值枚举→INTEGER、java.sql.Blob→BINARY。
 * @author zhongxuchen
 */
@DisplayName("lambda类型校验↔绑定层契约矩阵与raw SQL不变量统一性")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class LambdaTypeContractRawH2Test {

	private static final String URL = "jdbc:h2:mem:lambdatype;DB_CLOSE_DELAY=-1";
	private static JdbcDataSource dataSource;
	private static SqlToyContext context;
	private static LightDao lightDao;

	/** 无自定义字段枚举:getEnumValue返回name(),按VARCHAR存储 */
	public enum ContractStatus {
		ACTIVE, INACTIVE
	}

	/** 带值枚举:getValue()返回Integer,getEnumValue返回1/2,可绑定INTEGER列 */
	public enum ContractLevel {
		LOW(1), HIGH(2);

		private final int value;

		ContractLevel(int value) {
			this.value = value;
		}

		public int getValue() {
			return value;
		}
	}

	@Entity(tableName = "type_contract")
	public static class WideRow implements Serializable {

		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID")
		private Integer id;

		@Column(name = "INT_COL")
		private Integer intCol;

		@Column(name = "BIG_COL")
		private Long bigCol;

		@Column(name = "DEC_COL")
		private BigDecimal decCol;

		@Column(name = "DBL_COL")
		private Double dblCol;

		@Column(name = "STR_COL")
		private String strCol;

		@Column(name = "BOOL_COL")
		private Boolean boolCol;

		// Integer字段显式BOOLEAN(MySQL tinyint(1)常见映射)
		@Column(name = "INT_BOOL_COL", type = Types.BOOLEAN)
		private Integer intBoolCol;

		// Integer字段显式BIT
		@Column(name = "BIT_COL", type = Types.BIT)
		private Integer bitCol;

		@Column(name = "BIN_COL")
		private byte[] binCol;

		@Column(name = "DATE_COL")
		private LocalDate dateCol;

		@Column(name = "TS_COL")
		private LocalDateTime tsCol;

		@Column(name = "ENUM_COL", type = Types.VARCHAR)
		private ContractStatus enumCol;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public Integer getIntCol() {
			return intCol;
		}

		public void setIntCol(Integer intCol) {
			this.intCol = intCol;
		}

		public Long getBigCol() {
			return bigCol;
		}

		public void setBigCol(Long bigCol) {
			this.bigCol = bigCol;
		}

		public BigDecimal getDecCol() {
			return decCol;
		}

		public void setDecCol(BigDecimal decCol) {
			this.decCol = decCol;
		}

		public Double getDblCol() {
			return dblCol;
		}

		public void setDblCol(Double dblCol) {
			this.dblCol = dblCol;
		}

		public String getStrCol() {
			return strCol;
		}

		public void setStrCol(String strCol) {
			this.strCol = strCol;
		}

		public Boolean getBoolCol() {
			return boolCol;
		}

		public void setBoolCol(Boolean boolCol) {
			this.boolCol = boolCol;
		}

		public Integer getIntBoolCol() {
			return intBoolCol;
		}

		public void setIntBoolCol(Integer intBoolCol) {
			this.intBoolCol = intBoolCol;
		}

		public Integer getBitCol() {
			return bitCol;
		}

		public void setBitCol(Integer bitCol) {
			this.bitCol = bitCol;
		}

		public byte[] getBinCol() {
			return binCol;
		}

		public void setBinCol(byte[] binCol) {
			this.binCol = binCol;
		}

		public LocalDate getDateCol() {
			return dateCol;
		}

		public void setDateCol(LocalDate dateCol) {
			this.dateCol = dateCol;
		}

		public LocalDateTime getTsCol() {
			return tsCol;
		}

		public void setTsCol(LocalDateTime tsCol) {
			this.tsCol = tsCol;
		}

		public ContractStatus getEnumCol() {
			return enumCol;
		}

		public void setEnumCol(ContractStatus enumCol) {
			this.enumCol = enumCol;
		}
	}

	/** having分组聚合结果VO,无注解,按select别名映射 */
	public static class GroupVO {

		private String enumCol;
		private Long cnt;

		public String getEnumCol() {
			return enumCol;
		}

		public void setEnumCol(String enumCol) {
			this.enumCol = enumCol;
		}

		public Long getCnt() {
			return cnt;
		}

		public void setCnt(Long cnt) {
			this.cnt = cnt;
		}
	}

	/** JoinCol.raw字面量执行结果VO */
	public static class RawLitVO {

		private String lit;

		public String getLit() {
			return lit;
		}

		public void setLit(String lit) {
			this.lit = lit;
		}
	}

	@BeforeAll
	public static void init() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists type_contract");
			st.execute("create table type_contract (id int primary key, int_col int, big_col bigint, "
					+ "dec_col numeric(12,2), dbl_col double, str_col varchar(64), bool_col boolean, "
					+ "int_bool_col boolean, bit_col tinyint, bin_col varbinary(64), date_col date, "
					+ "ts_col timestamp, enum_col varchar(20))");
			st.execute("insert into type_contract values (1,100,100,100.00,100.5,'100',true,true,1,X'0102',"
					+ "'2026-01-01','2026-01-01 10:30:15','ACTIVE')");
			st.execute("insert into type_contract values (2,200,200,200.25,200.25,'200',false,false,0,X'0304',"
					+ "'2026-01-02','2026-01-02 08:00:00','INACTIVE')");
			st.execute("insert into type_contract values (3,0,0,0.00,0.0,'ACTIVE',true,true,5,X'0506',"
					+ "'2026-01-03','2026-01-03 00:00:00','ACTIVE')");
			st.execute("insert into type_contract values (4,1,1,1.00,1.0,'1',false,false,0,X'0102',"
					+ "'2026-01-04','2026-01-04 12:00:00','INACTIVE')");
			st.execute("insert into type_contract values (5,5,5,5.00,5.0,'2026-01-01T10:30:15',false,false,1,X'0708',"
					+ "'2026-01-05','2026-01-05 10:30:15','ACTIVE')");
			st.execute("insert into type_contract values (6,6,6,6.00,6.0,'2026-01-01 10:30:15',true,true,1,X'090A',"
					+ "'2026-01-06','2026-01-06 10:30:15','INACTIVE')");
			st.execute("insert into type_contract values (7,7,7,7.00,7.0,'100.5',false,false,0,X'0B0C',"
					+ "'2026-01-07','2026-01-07 10:30:15','INACTIVE')");
		}
		dataSource = new JdbcDataSource();
		dataSource.setURL(URL);
		dataSource.setUser("sa");
		context = new SqlToyContext();
		context.setDefaultDataSource(dataSource);
		context.initialize();
		lightDao = new DefaultLightDaoImpl(context);
	}

	private static List<Integer> ids(List<WideRow> rows) {
		return rows.stream().map(WideRow::getId).sorted().collect(Collectors.toList());
	}

	private static Map<String, Object> param(String name, Object value) {
		Map<String, Object> map = new HashMap<>();
		map.put(name, value);
		return map;
	}

	private static WideRow row(int id) {
		return lightDao.lambdaQuery(WideRow.class).eq(WideRow::getId, id).getOne();
	}

	// ==================== A1:合法值类型矩阵(默认typeCheck,执行级命中) ====================

	@Test
	@Order(1)
	@DisplayName("A1数值族:Integer/Long/Short/BigDecimal→INTEGER、Integer→BIGINT、Integer/Double→DECIMAL/DOUBLE均放行且命中")
	public void testNumericFamilyCompatible() {
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, 100).find()));
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, 100L).find()));
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, (short) 100).find()));
		assertEquals(Arrays.asList(1),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, new BigDecimal("100")).find()));
		assertEquals(Arrays.asList(2), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBigCol, 200L).find()));
		assertEquals(Arrays.asList(2), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBigCol, 200).find()));
		assertEquals(Arrays.asList(2),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBigCol, new BigDecimal("200")).find()));
		assertEquals(Arrays.asList(2),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getDecCol, new BigDecimal("200.25")).find()));
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getDecCol, 100).find()));
		assertEquals(Arrays.asList(2), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getDecCol, 200.25d).find()));
		assertEquals(Arrays.asList(5), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getDblCol, 5).find()));
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getDblCol, 100.5d).find()));
		assertEquals(Arrays.asList(1),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getDblCol, new BigDecimal("100.5")).find()));
	}

	@Test
	@Order(2)
	@DisplayName("A1BigDecimal→INTEGER精确比较不截断:100.5不命中int_col=100")
	public void testBigDecimalToIntegerExact() {
		assertTrue(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, new BigDecimal("100.5")).find().isEmpty());
		WideRow one = lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, new BigDecimal("100")).getOne();
		assertNotNull(one);
		assertEquals(1, one.getId().intValue());
	}

	@Test
	@Order(3)
	@DisplayName("A1文本族:String/Character/枚举→VARCHAR放行命中;枚举字段eq枚举/字符串/in均命中")
	public void testTextFamilyCompatible() {
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getStrCol, "100").find()));
		assertEquals(Arrays.asList(4),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getStrCol, Character.valueOf('1')).find()));
		// 中央绑定Enum→VARCHAR走setString(name),String字段绑枚举值放行(既有E2口径,宽表复证)
		assertEquals(Arrays.asList(3),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getStrCol, ContractStatus.ACTIVE).find()));
		assertEquals(Arrays.asList(1, 3, 5),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getEnumCol, ContractStatus.ACTIVE).find()));
		assertEquals(Arrays.asList(2, 4, 6, 7),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getEnumCol, "INACTIVE").find()));
		assertEquals(7, lightDao.lambdaQuery(WideRow.class)
				.in(WideRow::getEnumCol, Arrays.asList(ContractStatus.ACTIVE, ContractStatus.INACTIVE)).find().size());
	}

	@Test
	@Order(4)
	@DisplayName("A1布尔族:Boolean→BOOLEAN、Integer0/1→BOOLEAN、Integer字段BOOLEAN、BIT任意Integer放行命中")
	public void testBooleanFamilyCompatible() {
		assertEquals(Arrays.asList(1, 3, 6), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBoolCol, true).find()));
		assertEquals(Arrays.asList(2, 4, 5, 7),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBoolCol, false).find()));
		assertEquals(Arrays.asList(1, 3, 6), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBoolCol, 1).find()));
		assertEquals(Arrays.asList(2, 4, 5, 7), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBoolCol, 0).find()));
		assertEquals(Arrays.asList(1, 3, 6),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntBoolCol, 1).find()));
		assertEquals(Arrays.asList(2, 4, 5, 7),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntBoolCol, 0).find()));
		// BIT不收紧0/1:tinyint状态码/位掩码任意Integer合法(绑定setInt原样)
		assertEquals(Arrays.asList(3), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBitCol, 5).find()));
		assertEquals(Arrays.asList(2, 4, 7), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBitCol, 0).find()));
		assertEquals(Arrays.asList(1, 5, 6), ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBitCol, 1).find()));
	}

	@Test
	@Order(5)
	@DisplayName("A1二进制族:byte[]→BINARY的eq/in/ne整体绑定放行命中(不逐字节展开)")
	public void testBinaryFamilyCompatible() {
		assertEquals(Arrays.asList(1, 4),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBinCol, new byte[] { 1, 2 }).find()));
		assertEquals(Arrays.asList(1, 2, 4), ids(lightDao.lambdaQuery(WideRow.class)
				.in(WideRow::getBinCol, Arrays.asList(new byte[] { 1, 2 }, new byte[] { 3, 4 })).find()));
		assertEquals(Arrays.asList(2, 3, 5, 6, 7),
				ids(lightDao.lambdaQuery(WideRow.class).ne(WideRow::getBinCol, new byte[] { 1, 2 }).find()));
	}

	@Test
	@Order(6)
	@DisplayName("A1时间族:LocalDate/sql.Date→DATE、LocalDateTime/Timestamp→TIMESTAMP、between放行命中")
	public void testTemporalFamilyCompatible() {
		assertEquals(Arrays.asList(2),
				ids(lightDao.lambdaQuery(WideRow.class).eq(WideRow::getDateCol, LocalDate.of(2026, 1, 2)).find()));
		assertEquals(Arrays.asList(2), ids(lightDao.lambdaQuery(WideRow.class)
				.eq(WideRow::getDateCol, java.sql.Date.valueOf("2026-01-02")).find()));
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(WideRow.class)
				.eq(WideRow::getTsCol, LocalDateTime.of(2026, 1, 1, 10, 30, 15)).find()));
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(WideRow.class)
				.eq(WideRow::getTsCol, Timestamp.valueOf("2026-01-01 10:30:15")).find()));
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(WideRow.class).between(WideRow::getTsCol,
				LocalDateTime.of(2026, 1, 1, 0, 0), LocalDateTime.of(2026, 1, 2, 0, 0)).find()));
		assertEquals(Arrays.asList(1, 3, 4, 5, 6, 7),
				ids(lightDao.lambdaQuery(WideRow.class).between(WideRow::getIntCol, 0, 100).find()));
	}

	@Test
	@Order(7)
	@DisplayName("A1元组inb逐元素typeCheck:合法元组命中、非法元素装配期拒绝")
	public void testInbTupleTypeCheck() {
		Collection<LambdaFn<WideRow, ?>> cols = Arrays.<LambdaFn<WideRow, ?>>asList(WideRow::getId, WideRow::getIntCol);
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(WideRow.class)
				.inb(cols, java.util.Collections.singletonList(new Object[] { 1, 100 })).find()));
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(WideRow.class)
				.inb(cols, java.util.Collections.singletonList(new Object[] { 1, "100" })).find());
	}

	// ==================== A2:非法值拒绝矩阵(默认typeCheck,装配期响亮拒绝) ====================

	@Test
	@Order(10)
	@DisplayName("A2缺口:String→INTEGER/BIGINT/DECIMAL/DOUBLE被拒(绑定层setTextParam支持文本解析,SET路径可写)")
	public void testStringToNumericRejected() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, "100").find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBigCol, "200").find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getDecCol, "200.25").find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getDblCol, "100.5").find());
	}

	@Test
	@Order(11)
	@DisplayName("A2缺口:String→BOOLEAN被拒(绑定层setTextParam对'true'/'1'走setBoolean,SET路径可写)")
	public void testStringToBooleanRejected() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBoolCol, "true").find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBoolCol, "1").find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntBoolCol, "true").find());
	}

	@Test
	@Order(12)
	@DisplayName("A2fail-closed:Integer非0/1→BOOLEAN装配期拒绝(防绑定层==1静默落false)")
	public void testNonBinaryIntegerToBooleanFailClosed() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBoolCol, 5).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBoolCol, 2).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBoolCol, -1).find());
	}

	@Test
	@Order(13)
	@DisplayName("A2缺口:Integer/Long/BigDecimal/Double→VARCHAR被拒(绑定层setNumberParam走setString,SET路径可写)")
	public void testNumericToVarcharRejected() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getStrCol, 100).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getStrCol, 100L).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getStrCol, new BigDecimal("100")).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getStrCol, 100.5d).find());
	}

	@Test
	@Order(14)
	@DisplayName("A2缺口:Boolean→VARCHAR与Boolean→INTEGER被拒(绑定层setString'1'/'0'、setInt1/0,SET路径可写)")
	public void testBooleanToTextAndIntegerRejected() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getStrCol, true).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getStrCol, false).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, true).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, false).find());
	}

	@Test
	@Order(15)
	@DisplayName("A2缺口:LocalDateTime/Timestamp/util.Date→VARCHAR被拒(绑定层setDateTimeParam走setString格式化,SET路径可写)")
	public void testTemporalToVarcharRejected() {
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(WideRow.class)
				.eq(WideRow::getStrCol, LocalDateTime.of(2026, 1, 1, 10, 30, 15)).find());
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(WideRow.class)
				.eq(WideRow::getStrCol, Timestamp.valueOf("2026-01-01 10:30:15")).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getStrCol, new java.util.Date()).find());
	}

	@Test
	@Order(16)
	@DisplayName("A2缺口:String→DATE/TIMESTAMP被拒(绑定层setTextParam走DateUtil解析,SET路径可写)")
	public void testStringToTemporalRejected() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getTsCol, "2026-01-01 10:30:15").find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getDateCol, "2026-01-02").find());
	}

	@Test
	@Order(17)
	@DisplayName("A2缺口:带值枚举→INTEGER被拒(绑定层setObject(getEnumValue)=Integer可写);String→BINARY、byte[]→VARCHAR拒绝")
	public void testEnumToIntegerAndBinaryMisuseRejected() {
		// ContractLevel.LOW的getEnumValue为Integer1,绑定层Enum非VARCHAR走setObject(1)可落INTEGER列,校验层按Number拒绝
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, ContractLevel.LOW).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBinCol, "0102").find());
		// byte[]对非二进制列:数组分支拒绝(二进制标量豁免仅限BINARY族)
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getStrCol, new byte[] { 1 }).find());
	}

	@Test
	@Order(18)
	@DisplayName("A2形态守卫:eq拒集合、in拒非法元素、between拒非法边界、Long→BOOLEAN与Character→INTEGER拒绝")
	public void testShapeAndEdgeRejections() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, Arrays.asList(1, 2)).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).in(WideRow::getIntCol, Arrays.asList(100, "200")).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).between(WideRow::getIntCol, "0", "100").find());
		// Long→BOOLEAN:校验层仅放行Boolean/Integer;绑定层setLong透传,MySQL tinyint(1)可隐式转换,
		// H2比较方向不确定——潜在缺口,需真库复核,此处仅断言校验层现状
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBoolCol, 1L).find());
		// Character→INTEGER:绑定层Character一律setString,DB隐式转换可能命中,校验层拒绝(次要缺口,需真库复核)
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, Character.valueOf('1')).find());
	}

	@Test
	@Order(19)
	@DisplayName("A2校验时机:构建期不校验,find装配期才拒绝,错误信息含type mismatch与typeCheck(false)指引")
	public void testTypeCheckTimingAndMessage() {
		LambdaQuery<WideRow> query = lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, "100");
		DataAccessException ex = assertThrows(DataAccessException.class, query::find);
		assertTrue(ex.getMessage().contains("type mismatch"), ex.getMessage());
		assertTrue(ex.getMessage().contains("typeCheck(false)"), ex.getMessage());
	}

	// ==================== A3:typeCheck(false) where安全隐式转换 + valueFilter交互 ====================

	@Test
	@Order(20)
	@DisplayName("A3typeCheck(false):String→INTEGER/BIGINT/DECIMAL where真实命中(参数侧隐式转换,H2安全)")
	public void testTypeCheckOffStringToNumericWhere() {
		assertEquals(Arrays.asList(1),
				ids(lightDao.lambdaQuery(WideRow.class).typeCheck(false).eq(WideRow::getIntCol, "100").find()));
		assertEquals(Arrays.asList(2),
				ids(lightDao.lambdaQuery(WideRow.class).typeCheck(false).eq(WideRow::getBigCol, "200").find()));
		assertEquals(Arrays.asList(2),
				ids(lightDao.lambdaQuery(WideRow.class).typeCheck(false).eq(WideRow::getDecCol, "200.25").find()));
	}

	@Test
	@Order(21)
	@DisplayName("A3typeCheck(false):String→TIMESTAMP/DATE where真实命中(参数侧隐式转换,H2安全)")
	public void testTypeCheckOffStringToTemporalWhere() {
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(WideRow.class).typeCheck(false)
				.eq(WideRow::getTsCol, "2026-01-01 10:30:15").find()));
		assertEquals(Arrays.asList(2),
				ids(lightDao.lambdaQuery(WideRow.class).typeCheck(false).eq(WideRow::getDateCol, "2026-01-02").find()));
	}

	@Test
	@Order(22)
	@DisplayName("A3valueFilter×typeCheck:默认NON_NULL跳过null、放行null恒不匹配、ignore哨兵、typeCheck不改变过滤")
	public void testValueFilterTypeCheckInteraction() {
		// 默认NON_NULL:null条件跳过→全表
		assertEquals(7L, lightDao.lambdaQuery(WideRow.class).eq(WideRow::getIntCol, null).count());
		// 放行null:eq渲染int_col=:p(null)→恒不匹配;null绕过typeCheck不报类型错
		assertEquals(0L, lightDao.lambdaQuery(WideRow.class).valueFilter(v -> true).eq(WideRow::getIntCol, null).count());
		assertEquals(0L, lightDao.lambdaQuery(WideRow.class).valueFilter(v -> true).eq(WideRow::getStrCol, null).count());
		// typeCheck(false)不改变值过滤:null仍被默认NON_NULL跳过
		assertEquals(7L, lightDao.lambdaQuery(WideRow.class).typeCheck(false).eq(WideRow::getIntCol, null).count());
		// ignore哨兵:-1跳过,100生效
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(WideRow.class).valueFilter(ValueFilter.ignore(-1))
				.eq(WideRow::getIntCol, -1).eq(WideRow::getIntCol, 100).find()));
	}

	// ==================== B:raw四入口不变量统一性 ====================

	@Test
	@Order(30)
	@DisplayName("B1四入口裸:p1统一拒绝:inSql/having/last/JoinCol.raw同一守卫同一错误口径")
	public void testRawFourEntriesRejectBareInternalParam() {
		DataAccessException inSqlEx = assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(WideRow.class)
				.inSql(WideRow::getId, "select id from type_contract where int_col = :p1"));
		DataAccessException havingEx = assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).having("count(*) > :p1", null));
		DataAccessException lastEx = assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).last("limit :p1"));
		DataAccessException rawEx = assertThrows(DataAccessException.class, () -> JoinCol.raw("int_col + :p1"));
		for (DataAccessException ex : Arrays.asList(inSqlEx, havingEx, lastEx, rawEx)) {
			assertTrue(ex.getMessage().contains("internal condition parameter"), ex.getMessage());
			assertTrue(ex.getMessage().contains(":p1"), ex.getMessage());
		}
	}

	@Test
	@Order(31)
	@DisplayName("B2四入口字面量':p1'统一放行:守卫不误拒,inSql/having/JoinCol.raw执行级验证")
	public void testRawFourEntriesAllowQuotedLiteral() {
		assertDoesNotThrow(() -> lightDao.lambdaQuery(WideRow.class)
				.inSql(WideRow::getId, "select id from type_contract where str_col <> ':p1'"));
		assertDoesNotThrow(() -> lightDao.lambdaQuery(WideRow.class).having("count(*) >= 1 and ':p1' = ':p1'", null));
		assertDoesNotThrow(() -> lightDao.lambdaQuery(WideRow.class).last("limit 2 /* ':p1' */"));
		assertNotNull(JoinCol.raw("replace(str_col, ':p1', '')"));
		// inSql字面量执行:无str_col=':p1'行,全表命中
		assertEquals(7L, lightDao.lambdaQuery(WideRow.class)
				.inSql(WideRow::getId, "select id from type_contract where str_col <> ':p1'").count());
		// having字面量执行:两个分组均满足
		List<GroupVO> groups = lightDao.lambdaQuery(GroupVO.class)
				.select(JoinCol.of(WideRow::getEnumCol).as("enumCol"), JoinCol.count(WideRow::getId).as("cnt"))
				.from(WideRow.class).groupBy(WideRow::getEnumCol)
				.having("count(*) >= 1 and ':p1' = ':p1'", null).find();
		assertEquals(2, groups.size());
		// JoinCol.raw字面量执行:replace命中字面量':p1'替换为X
		List<RawLitVO> lits = lightDao.lambdaQuery(RawLitVO.class)
				.select(JoinCol.raw("replace('a:p1b', ':p1', 'X')").as("lit")).from(WideRow.class)
				.eq(WideRow::getId, 1).find();
		assertEquals(1, lits.size());
		assertEquals("aXb", lits.get(0).getLit());
	}

	@Test
	@Order(32)
	@DisplayName("B3外部参数名守卫:inSql/having的paramMap键p\\d+与*SqlToyExtParam拒绝,合法名放行且真实绑定")
	public void testExternalParamNameGuards() {
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(WideRow.class)
				.inSql(WideRow::getId, "select id from type_contract", param("p1", 1)));
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).having("count(*) > 1", param("p2", 1)));
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(WideRow.class)
				.inSql(WideRow::getId, "select id from type_contract", param("xSqlToyExtParam", 1)));
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(WideRow.class).having("count(*) > 1", param("ySqlToyExtParam", 1)));
		// 合法外部名inSql执行级:子查询int_col=:minVal真实绑定100→仅id1
		assertEquals(1L, lightDao.lambdaQuery(WideRow.class)
				.inSql(WideRow::getId, "select id from type_contract where int_col = :minVal", param("minVal", 100))
				.count());
		// 合法外部名having执行级:count(*)>=:minCnt=4仅INACTIVE分组(4行)满足
		List<GroupVO> groups = lightDao.lambdaQuery(GroupVO.class)
				.select(JoinCol.of(WideRow::getEnumCol).as("enumCol"), JoinCol.count(WideRow::getId).as("cnt"))
				.from(WideRow.class).groupBy(WideRow::getEnumCol)
				.having("count(*) >= :minCnt", param("minCnt", 4)).find();
		assertEquals(1, groups.size());
		assertEquals("INACTIVE", groups.get(0).getEnumCol());
		assertEquals(4L, groups.get(0).getCnt().longValue());
	}

	@Test
	@Order(33)
	@DisplayName("B4last/JoinCol.raw无paramMap机制:合法raw片段join通道真实执行(last限流、raw表达式)")
	public void testLastAndRawLegalExecution() {
		// last单表通道不支持,join通道(select(JoinCol.raw)强制)真实执行
		List<WideRow> top2 = lightDao.lambdaQuery(WideRow.class).select(JoinCol.raw("*")).from(WideRow.class)
				.orderByAsc(WideRow::getId).last("limit 2").find();
		assertEquals(2, top2.size());
		assertEquals(1, top2.get(0).getId().intValue());
		assertEquals(2, top2.get(1).getId().intValue());
		// raw窗口函数片段执行(与既有join测试同口径,宽表复证;cast为varchar避免结果映射歧义)
		List<RawLitVO> rows = lightDao.lambdaQuery(RawLitVO.class)
				.select(JoinCol.raw("cast(ROW_NUMBER() OVER(ORDER BY ID) as varchar)").as("lit")).from(WideRow.class)
				.eq(WideRow::getId, 1).find();
		assertEquals(1, rows.size());
		assertEquals("1", rows.get(0).getLit());
	}

	@Test
	@Order(34)
	@DisplayName("B5守卫精度::p10拒绝;:p1x/:P1非内部名放行;''双写与反斜杠转义字面量放行;双引号按字面量掩码")
	public void testGuardPrecisionAndEscapes() {
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(WideRow.class)
				.inSql(WideRow::getId, "select id from type_contract where int_col = :p10"));
		// \\b词边界:p1x/p1_不是纯p数字内部名,放行(执行期由中央解析按外部名处理)
		assertDoesNotThrow(() -> lightDao.lambdaQuery(WideRow.class)
				.inSql(WideRow::getId, "select id from type_contract where str_col = :p1x"));
		assertDoesNotThrow(() -> lightDao.lambdaQuery(WideRow.class)
				.inSql(WideRow::getId, "select id from type_contract where str_col = :P1"));
		// ''双写转义:字面量内:p1不误拒
		assertDoesNotThrow(() -> lightDao.lambdaQuery(WideRow.class)
				.inSql(WideRow::getId, "select id from type_contract where str_col = 'it''s :p1'"));
		// 反斜杠转义(MySQL口径):掩码支持\\',H2默认反斜杠非转义,执行语义需真库复核,此处仅守卫级
		assertDoesNotThrow(() -> lightDao.lambdaQuery(WideRow.class)
				.inSql(WideRow::getId, "select id from type_contract where str_col = 'it\\'s :p1'"));
		// 双引号:掩码按字面量处理放行;H2/PG双引号是标识符,执行语义库相关,需真库复核,此处仅守卫级
		assertDoesNotThrow(() -> lightDao.lambdaQuery(WideRow.class)
				.inSql(WideRow::getId, "select id from type_contract where str_col = \":p1\""));
	}

	@Test
	@Order(35)
	@DisplayName("B6门控统一(已修复):condition=false时inSql/having/last均跳过守卫,JoinCol.raw工厂期恒守卫")
	public void testConditionFalseGatingInconsistency() {
		// inSql(false):提前skipCondition,守卫不执行,:p1与坏键均放行
		LambdaQuery<WideRow> inSqlQuery = lightDao.lambdaQuery(WideRow.class);
		assertDoesNotThrow(() -> inSqlQuery.inSql(false, WideRow::getId,
				"select id from type_contract where int_col = :p1", null));
		assertEquals(7L, inSqlQuery.count());
		assertDoesNotThrow(() -> lightDao.lambdaQuery(WideRow.class).inSql(false, WideRow::getId,
				"select id from type_contract", param("p1", 1)));
		// last(false):守卫受condition门控,放行
		LambdaQuery<WideRow> lastQuery = lightDao.lambdaQuery(WideRow.class);
		assertDoesNotThrow(() -> lastQuery.last(false, "limit :p1"));
		assertEquals(7L, lastQuery.count());
		// having(false):修复后守卫受condition门控,与inSql/last统一放行(禁用条件不渲染亦不守卫)
		assertDoesNotThrow(() -> lightDao.lambdaQuery(WideRow.class).having(false, "count(*) > :p1", null));
		assertDoesNotThrow(() -> lightDao.lambdaQuery(WideRow.class).having(false, "count(*) > 1", param("p1", 1)));
		// JoinCol.raw工厂期恒守卫,与condition无关
		assertThrows(DataAccessException.class, () -> JoinCol.raw("x + :p1"));
	}

	// ==================== A4:SET路径绑定矩阵(带类型绑定,确定性证明绑定层能力;mutate行7) ====================

	@Test
	@Order(40)
	@DisplayName("A4缺口证明:String→BOOLEAN默认拒绝;typeCheck(false)走setBoolean,'true'/'1'→true、其余文本静默false")
	public void testSetStringToBooleanBinding() {
		assertThrows(DataAccessException.class, () -> lightDao.lambdaUpdate(WideRow.class)
				.set(WideRow::getBoolCol, "true").eq(WideRow::getId, 7).update());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getBoolCol, "true").eq(WideRow::getId, 7).update());
		assertTrue(row(7).getBoolCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getBoolCol, "1").eq(WideRow::getId, 7).update());
		assertTrue(row(7).getBoolCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getBoolCol, "0").eq(WideRow::getId, 7).update());
		assertFalse(row(7).getBoolCol());
		// 绑定层语义:非'true'/'1'文本一律setBoolean(false)——静默落false,校验层默认拒绝正是防此
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getBoolCol, "xyz").eq(WideRow::getId, 7).update());
		assertFalse(row(7).getBoolCol());
	}

	@Test
	@Order(41)
	@DisplayName("A4fail-closed证明:Integer0/1→BOOLEAN放行;5默认拒绝,typeCheck(false)按==1规则静默写false")
	public void testSetIntegerToBooleanBinding() {
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).set(WideRow::getBoolCol, 1).eq(WideRow::getId, 7).update());
		assertTrue(row(7).getBoolCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).set(WideRow::getBoolCol, 0).eq(WideRow::getId, 7).update());
		assertFalse(row(7).getBoolCol());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaUpdate(WideRow.class).set(WideRow::getBoolCol, 5).eq(WideRow::getId, 7).update());
		// SET带类型绑定Integer→BOOLEAN:5!=1→setBoolean(false),静默落false(fail-closed拒绝的根因)
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getBoolCol, 5).eq(WideRow::getId, 7).update());
		assertFalse(row(7).getBoolCol());
		// 注意:where路径绑定jdbcType=OTHER,setInt(5)透传,H2/MySQL对int↔boolean比较方向各异,
		// eq(boolCol,5) typeCheck(false)的命中行需真库复核,与SET路径语义可能相反
	}

	@Test
	@Order(42)
	@DisplayName("A4缺口证明:Integer/Long/BigDecimal/Double→VARCHAR默认拒绝;typeCheck(false)走setString读回一致")
	public void testSetNumericToVarcharBinding() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaUpdate(WideRow.class).set(WideRow::getStrCol, 100).eq(WideRow::getId, 7).update());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getStrCol, 100).eq(WideRow::getId, 7).update());
		assertEquals("100", row(7).getStrCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getStrCol, 200L).eq(WideRow::getId, 7).update());
		assertEquals("200", row(7).getStrCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getStrCol, new BigDecimal("200.25")).eq(WideRow::getId, 7).update());
		assertEquals("200.25", row(7).getStrCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getStrCol, 100.5d).eq(WideRow::getId, 7).update());
		assertEquals("100.5", row(7).getStrCol());
	}

	@Test
	@Order(43)
	@DisplayName("A4缺口证明:Boolean→VARCHAR默认拒绝;typeCheck(false)走setString('1'/'0')读回一致")
	public void testSetBooleanToVarcharBinding() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaUpdate(WideRow.class).set(WideRow::getStrCol, true).eq(WideRow::getId, 7).update());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getStrCol, true).eq(WideRow::getId, 7).update());
		assertEquals("1", row(7).getStrCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getStrCol, false).eq(WideRow::getId, 7).update());
		assertEquals("0", row(7).getStrCol());
	}

	@Test
	@Order(44)
	@DisplayName("A4缺口证明:Boolean→INTEGER默认拒绝;typeCheck(false)走setInt(1/0)读回一致")
	public void testSetBooleanToIntegerBinding() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaUpdate(WideRow.class).set(WideRow::getIntCol, true).eq(WideRow::getId, 7).update());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getIntCol, true).eq(WideRow::getId, 7).update());
		assertEquals(1, row(7).getIntCol().intValue());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getIntCol, false).eq(WideRow::getId, 7).update());
		assertEquals(0, row(7).getIntCol().intValue());
	}

	@Test
	@Order(45)
	@DisplayName("A4缺口证明:LocalDateTime/Timestamp→VARCHAR默认拒绝;typeCheck(false)走setString(ISO/横排格式)读回一致")
	public void testSetTemporalToVarcharBinding() {
		assertThrows(DataAccessException.class, () -> lightDao.lambdaUpdate(WideRow.class)
				.set(WideRow::getStrCol, LocalDateTime.of(2026, 1, 1, 10, 30, 15)).eq(WideRow::getId, 7).update());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getStrCol, LocalDateTime.of(2026, 1, 1, 10, 30, 15)).eq(WideRow::getId, 7).update());
		assertEquals("2026-01-01T10:30:15", row(7).getStrCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getStrCol, Timestamp.valueOf("2026-01-01 10:30:15")).eq(WideRow::getId, 7).update());
		assertEquals("2026-01-01 10:30:15", row(7).getStrCol());
	}

	@Test
	@Order(46)
	@DisplayName("A4缺口证明:String→INTEGER/BIGINT/DECIMAL默认拒绝;typeCheck(false)走文本解析绑定读回一致")
	public void testSetStringToNumericBinding() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaUpdate(WideRow.class).set(WideRow::getIntCol, "100").eq(WideRow::getId, 7).update());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getIntCol, "100").eq(WideRow::getId, 7).update());
		assertEquals(100, row(7).getIntCol().intValue());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getBigCol, "200").eq(WideRow::getId, 7).update());
		assertEquals(200L, row(7).getBigCol().longValue());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getDecCol, "200.25").eq(WideRow::getId, 7).update());
		assertEquals(0, new BigDecimal("200.25").compareTo(row(7).getDecCol()));
	}

	@Test
	@Order(47)
	@DisplayName("A4缺口证明:String→TIMESTAMP/DATE默认拒绝;typeCheck(false)走DateUtil解析绑定读回一致")
	public void testSetStringToTemporalBinding() {
		assertThrows(DataAccessException.class, () -> lightDao.lambdaUpdate(WideRow.class)
				.set(WideRow::getTsCol, "2026-01-01 10:30:15").eq(WideRow::getId, 7).update());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getTsCol, "2026-01-01 10:30:15").eq(WideRow::getId, 7).update());
		assertEquals(LocalDateTime.of(2026, 1, 1, 10, 30, 15), row(7).getTsCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getDateCol, "2026-01-02").eq(WideRow::getId, 7).update());
		assertEquals(LocalDate.of(2026, 1, 2), row(7).getDateCol());
	}

	@Test
	@Order(48)
	@DisplayName("A4缺口证明:带值枚举→INTEGER默认拒绝;typeCheck(false)走setObject(getEnumValue=Integer)读回一致")
	public void testSetValuedEnumToIntegerBinding() {
		assertThrows(DataAccessException.class, () -> lightDao.lambdaUpdate(WideRow.class)
				.set(WideRow::getIntCol, ContractLevel.LOW).eq(WideRow::getId, 7).update());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
				.set(WideRow::getIntCol, ContractLevel.LOW).eq(WideRow::getId, 7).update());
		assertEquals(1, row(7).getIntCol().intValue());
	}

	@Test
	@Order(49)
	@DisplayName("A4缺口证明:java.sql.Blob→BINARY默认拒绝;typeCheck(false)走setBytes读回一致")
	public void testSetBlobToBinaryBinding() throws Exception {
		try (Connection conn = dataSource.getConnection()) {
			Blob blob = conn.createBlob();
			blob.setBytes(1, new byte[] { 9, 9 });
			try {
				assertThrows(DataAccessException.class, () -> lightDao.lambdaUpdate(WideRow.class)
						.set(WideRow::getBinCol, blob).eq(WideRow::getId, 7).update());
				assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).typeCheck(false)
						.set(WideRow::getBinCol, blob).eq(WideRow::getId, 7).update());
				assertArrayEquals(new byte[] { 9, 9 }, row(7).getBinCol());
			} finally {
				blob.free();
			}
		}
	}

	@Test
	@Order(50)
	@DisplayName("A4BIT契约:Boolean→BIT校验放行,SET赋值H2转tinyint1/0;where比较绑定需真库复核")
	public void testSetBooleanToBitBinding() {
		// 校验层BIT放行Boolean;SET带类型绑定BIT非整型分支走setBoolean,H2赋值上下文转tinyint(1/0)
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).set(WideRow::getBitCol, true).eq(WideRow::getId, 7).update());
		assertEquals(1, row(7).getBitCol().intValue());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).set(WideRow::getBitCol, false).eq(WideRow::getId, 7).update());
		assertEquals(0, row(7).getBitCol().intValue());
		// where路径:校验放行(装配通过);执行期setBoolean vs tinyint比较方向H2/MySQL各异,需真库复核,不做执行硬断言
		LambdaQuery<WideRow> query = lightDao.lambdaQuery(WideRow.class).eq(WideRow::getBitCol, true);
		query.assemble(context::getEntityMeta);
		assertNotNull(query.getSql());
	}

	@Test
	@Order(51)
	@DisplayName("A4正向SET契约:枚举→VARCHAR、Character→VARCHAR、byte[]→BINARY、BigDecimal→INTEGER默认放行读回一致")
	public void testSetPositiveContracts() {
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).set(WideRow::getEnumCol, ContractStatus.INACTIVE)
				.eq(WideRow::getId, 7).update());
		assertEquals(ContractStatus.INACTIVE, row(7).getEnumCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).set(WideRow::getStrCol, ContractStatus.ACTIVE)
				.eq(WideRow::getId, 7).update());
		assertEquals("ACTIVE", row(7).getStrCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).set(WideRow::getStrCol, Character.valueOf('X'))
				.eq(WideRow::getId, 7).update());
		assertEquals("X", row(7).getStrCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).set(WideRow::getBinCol, new byte[] { 7, 7 })
				.eq(WideRow::getId, 7).update());
		assertArrayEquals(new byte[] { 7, 7 }, row(7).getBinCol());
		assertEquals(1L, lightDao.lambdaUpdate(WideRow.class).set(WideRow::getIntCol, new BigDecimal("42"))
				.eq(WideRow::getId, 7).update());
		assertEquals(42, row(7).getIntCol().intValue());
	}
}
