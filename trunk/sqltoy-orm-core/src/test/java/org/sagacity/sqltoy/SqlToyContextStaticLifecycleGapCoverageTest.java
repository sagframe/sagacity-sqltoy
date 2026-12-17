package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.model.OverTimeSql;
import org.sagacity.sqltoy.plugins.FirstBizCodeTrace;
import org.sagacity.sqltoy.plugins.OverTimeSqlHandler;
import org.sagacity.sqltoy.plugins.formater.SqlFormater;
import org.sagacity.sqltoy.plugins.formater.impl.DefaultSqlFormater;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.plugins.id.impl.SnowflakeIdGenerator;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.ReservedWordsUtil;
import org.sagacity.sqltoy.utils.SnowflakeIdWorker;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.model.SqlInjectionLevel;

/**
 * 补齐静态首占生命周期测试缺口:dirty 投影、destroy 还原矩阵、Snowflake 实例更换、
 * 存活兄弟 Context 跳变、并行 init/destroy、仅 destroy 隔离、负向空配置。
 */
public class SqlToyContextStaticLifecycleGapCoverageTest {

	@SuppressWarnings("unchecked")
	private static Set<String> owners() throws Exception {
		Field field = SqlToyContext.class.getDeclaredField("STATIC_STATE_OWNERS");
		field.setAccessible(true);
		return (Set<String>) field.get(null);
	}

	@SuppressWarnings("unchecked")
	private static List<IFunction> functionConverts() throws Exception {
		Field field = FunctionUtils.class.getDeclaredField("functionConverts");
		field.setAccessible(true);
		return (List<IFunction>) field.get(null);
	}

	private static Object staticField(Class<?> type, String name) throws Exception {
		Field field = type.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(null);
	}

	private static SnowflakeIdWorker currentIdWorker() throws Exception {
		Field field = SnowflakeIdGenerator.class.getDeclaredField("idWorker");
		field.setAccessible(true);
		return (SnowflakeIdWorker) field.get(null);
	}

	private static long workerIdOf(SnowflakeIdWorker worker) throws Exception {
		Field field = SnowflakeIdWorker.class.getDeclaredField("workerId");
		field.setAccessible(true);
		return field.getLong(worker);
	}

	private static long dataCenterIdOf(SnowflakeIdWorker worker) throws Exception {
		Field field = SnowflakeIdWorker.class.getDeclaredField("datacenterId");
		field.setAccessible(true);
		return field.getLong(worker);
	}

	@BeforeEach
	@AfterEach
	public void suiteHygiene() throws Exception {
		// 套件级卫生清理;具体用例正文中不依赖 clear 证明隔离(见 destroyAloneIsolatesNextContext)
		owners().clear();
		ReservedWordsUtil.clear();
		SqlUtil.restoreDefaultSqlInjectionKeyWords();
		SqlToyConstants.restoreDefaultWorkerAndDataCenterId();
		SnowflakeIdGenerator.resetWorker();
		FunctionUtils.clearFunctionConverts();
		DataSourceUtils.dialectMap = new IgnoreKeyCaseMap<String, String>();
		SqlToyConstants.dialectReturnPrimaryColumnCase = new IgnoreKeyCaseMap<String, String>();
		SqlToyConstants.FETCH_SIZE = -1;
		SqlToyConstants.executeSqlBlankToNull = true;
		SqlToyConstants.realDialectFirst = false;
		SqlToyConstants.DEFAULT_PAGE_SIZE = 10;
		SqlToyConstants.localDateTimeFormat = null;
		SqlToyConstants.localTimeFormat = null;
		SqlToyConstants.defaultStatementTimeout = null;
		SqlToyConstants.backslashEscaping = null;
		SqlToyConstants.keywordSign = "'";
		SqlToyConstants.defaultLocale = null;
		SqlToyConstants.distributeIdCacheExpireDays = null;
		SqlToyConstants.distributeIdKeyNamespace = null;
		SqlExecuteStat.setDebug(false);
		SqlExecuteStat.setOverTimeSqlHandler(null);
		SqlExecuteStat.setPrintSqlTimeoutMillis(8000);
		SqlExecuteStat.setSqlFormater(null);
		SqlExecuteStat.setSqlHighlight(false);
		SqlExecuteStat.firstBizCodeTrace = null;
	}

	private static SqlToyContext bare(String mem) {
		SqlToyContext context = new SqlToyContext();
		JdbcDataSource ds = new JdbcDataSource();
		ds.setURL("jdbc:h2:mem:" + mem + ";DB_CLOSE_DELAY=-1");
		ds.setUser("sa");
		context.setDefaultDataSource(ds);
		return context;
	}

	// ---------- dirty: set → init 必投影 ----------

	@Test
	public void allRuntimeDirtySettersProjectOnInit() throws Exception {
		OverTimeSqlHandler customHandler = new OverTimeSqlHandler() {
			@Override
			public void log(OverTimeSql overTimeSql) {
			}
		};
		SqlFormater formater = new DefaultSqlFormater();
		Object[][] cases = new Object[][] {
				{ "fetchSize", (Consumer<SqlToyContext>) c -> c.setFetchSize(77),
						(Runnable) () -> assertEquals(77, SqlToyConstants.FETCH_SIZE) },
				{ "executeSqlBlankToNull", (Consumer<SqlToyContext>) c -> c.setExecuteSqlBlankToNull(false),
						(Runnable) () -> assertFalse(SqlToyConstants.executeSqlBlankToNull) },
				{ "realDialectFirst", (Consumer<SqlToyContext>) c -> c.setRealDialectFirst(true),
						(Runnable) () -> assertTrue(SqlToyConstants.realDialectFirst) },
				{ "defaultPageSize", (Consumer<SqlToyContext>) c -> c.setDefaultPageSize(33),
						(Runnable) () -> assertEquals(33, SqlToyConstants.DEFAULT_PAGE_SIZE) },
				{ "localDateTimeFormat",
						(Consumer<SqlToyContext>) c -> c.setLocalDateTimeFormat("yyyy/MM/dd HH:mm:ss"),
						(Runnable) () -> assertEquals("yyyy/MM/dd HH:mm:ss", SqlToyConstants.localDateTimeFormat) },
				{ "localTimeFormat", (Consumer<SqlToyContext>) c -> c.setLocalTimeFormat("HH:mm"),
						(Runnable) () -> assertEquals("HH:mm", SqlToyConstants.localTimeFormat) },
				{ "defaultStatementTimeout", (Consumer<SqlToyContext>) c -> c.setDefaultStatementTimeout(42),
						(Runnable) () -> assertEquals(Integer.valueOf(42), SqlToyConstants.defaultStatementTimeout) },
				{ "backslashEscaping", (Consumer<SqlToyContext>) c -> c.setBackslashEscaping(Boolean.TRUE),
						(Runnable) () -> assertEquals(Boolean.TRUE, SqlToyConstants.backslashEscaping) },
				{ "debug", (Consumer<SqlToyContext>) c -> c.setDebug(true), (Runnable) () -> {
					try {
						assertEquals(Boolean.TRUE, staticField(SqlExecuteStat.class, "debug"));
					} catch (Exception e) {
						fail(e);
					}
				} },
				{ "overTimeSqlHandler", (Consumer<SqlToyContext>) c -> c.setOverTimeSqlHandler(customHandler),
						(Runnable) () -> assertEquals(customHandler, SqlExecuteStat.overTimeSqlHandler) },
				{ "printSqlTimeoutMillis", (Consumer<SqlToyContext>) c -> c.setPrintSqlTimeoutMillis(4321),
						(Runnable) () -> {
							try {
								assertEquals(4321, staticField(SqlExecuteStat.class, "printSqlTimeoutMillis"));
							} catch (Exception e) {
								fail(e);
							}
						} },
				{ "sqlFormater", (Consumer<SqlToyContext>) c -> c.setSqlFormater(formater), (Runnable) () -> {
					try {
						assertEquals(formater, staticField(SqlExecuteStat.class, "sqlFormater"));
					} catch (Exception e) {
						fail(e);
					}
				} },
				{ "sqlHighlight", (Consumer<SqlToyContext>) c -> c.setSqlHighlight(true), (Runnable) () -> {
					try {
						assertEquals(Boolean.TRUE, staticField(SqlExecuteStat.class, "sqlHighlight"));
					} catch (Exception e) {
						fail(e);
					}
				} } };
		for (Object[] row : cases) {
			String name = (String) row[0];
			@SuppressWarnings("unchecked")
			Consumer<SqlToyContext> configure = (Consumer<SqlToyContext>) row[1];
			Runnable assertProjected = (Runnable) row[2];
			owners().clear();
			SqlToyConstants.FETCH_SIZE = -1;
			SqlToyConstants.executeSqlBlankToNull = true;
			SqlToyConstants.realDialectFirst = false;
			SqlToyConstants.DEFAULT_PAGE_SIZE = 10;
			SqlToyConstants.localDateTimeFormat = null;
			SqlToyConstants.localTimeFormat = null;
			SqlToyConstants.defaultStatementTimeout = null;
			SqlToyConstants.backslashEscaping = null;
			SqlExecuteStat.setDebug(false);
			SqlExecuteStat.setOverTimeSqlHandler(null);
			SqlExecuteStat.setPrintSqlTimeoutMillis(8000);
			SqlExecuteStat.setSqlFormater(null);
			SqlExecuteStat.setSqlHighlight(false);

			SqlToyContext context = bare("dirty_" + name);
			configure.accept(context);
			context.initialize();
			try {
				assertTrue(owners().contains("runtimeConstants"), name + " 应认领 runtimeConstants");
				assertProjected.run();
			} finally {
				context.destroy();
			}
		}
	}

	// ---------- destroy 还原矩阵 ----------

	@Test
	public void destroyRestoresInjectionFunctionDialectLocaleDistributeAndTrace() throws Exception {
		FirstBizCodeTrace trace = stack -> stack == null || stack.length == 0 ? null : stack[0];
		Map<String, String> dialectMap = new HashMap<String, String>();
		dialectMap.put("customdb", "mysql");

		SqlToyContext owner = bare("destroy_matrix_owner");
		owner.setSqlInjectionRegexes(new String[] { "\\bonly_custom_inject\\b" });
		owner.setFunctionConverts("default");
		owner.setDialectMap(dialectMap);
		owner.setDefaultLocale("zh_CN");
		owner.setDistributeIdKeyNamespace("appx");
		owner.setDistributeIdCacheExpireDays(9);
		owner.setFirstBizCodeTrace(trace);
		owner.initialize();

		assertTrue(owners().contains("sqlInjectionRegexes"));
		assertTrue(owners().contains("functionConverts"));
		assertTrue(owners().contains("dialectMap"));
		assertTrue(owners().contains("defaultLocale"));
		assertTrue(owners().contains("distributeIdKeyNamespace"));
		assertTrue(owners().contains("distributeIdCacheExpireDays"));
		assertTrue(owners().contains("firstBizCodeTrace"));
		assertTrue(SqlUtil.isSqlInjection(SqlInjectionLevel.SQL_KEYWORD, "only_custom_inject x"));
		assertFalse(functionConverts().isEmpty());
		assertEquals("mysql", DataSourceUtils.dialectMap.get("customdb"));
		assertNotNull(SqlToyConstants.defaultLocale);
		assertEquals("zh", SqlToyConstants.defaultLocale.getLanguage());
		assertEquals("appx:", SqlToyConstants.getDistributeIdKeyNamespace());
		assertEquals(Integer.valueOf(9), SqlToyConstants.distributeIdCacheExpireDays);
		assertEquals(trace, SqlExecuteStat.firstBizCodeTrace);

		owner.destroy();

		assertFalse(owners().contains("sqlInjectionRegexes"));
		assertFalse(owners().contains("functionConverts"));
		assertFalse(owners().contains("dialectMap"));
		assertFalse(owners().contains("defaultLocale"));
		assertFalse(owners().contains("distributeIdKeyNamespace"));
		assertFalse(owners().contains("distributeIdCacheExpireDays"));
		assertFalse(owners().contains("firstBizCodeTrace"));
		assertFalse(SqlUtil.isSqlInjection(SqlInjectionLevel.SQL_KEYWORD, "only_custom_inject x"));
		assertTrue(functionConverts().isEmpty());
		assertTrue(DataSourceUtils.dialectMap.isEmpty());
		assertNull(SqlToyConstants.defaultLocale);
		assertEquals("", SqlToyConstants.getDistributeIdKeyNamespace());
		assertNull(SqlToyConstants.distributeIdCacheExpireDays);
		assertNull(SqlExecuteStat.firstBizCodeTrace);

		// destroy 后仅靠正规 destroy 已释放,新 context 可再认领(正文不调用 owners.clear)
		SqlToyContext next = bare("destroy_matrix_next");
		next.setSqlInjectionRegexes(new String[] { "\\bnext_inject\\b" });
		next.setFunctionConverts("default");
		next.initialize();
		try {
			assertTrue(owners().contains("sqlInjectionRegexes"));
			assertTrue(SqlUtil.isSqlInjection(SqlInjectionLevel.SQL_KEYWORD, "next_inject y"));
			assertFalse(functionConverts().isEmpty());
		} finally {
			next.destroy();
		}
	}

	// ---------- Snowflake: destroy 后 idWorker 实例与 worker 位必须更换 ----------

	@Test
	public void snowflakeIdWorkerInstanceReplacedAfterOwnerDestroy() throws Exception {
		SqlToyContext first = bare("snowflake_replace_first");
		first.setWorkerId(8);
		first.setDataCenterId(3);
		first.initialize();
		SnowflakeIdGenerator.getInstance().getId("t", null, null, null, null, "Long", 19, 0);
		SnowflakeIdWorker oldWorker = currentIdWorker();
		assertNotNull(oldWorker);
		assertEquals(8L, workerIdOf(oldWorker));
		assertEquals(3L, dataCenterIdOf(oldWorker));
		first.destroy();
		assertNull(currentIdWorker(), "destroy 后 idWorker 应被 reset 为 null");

		SqlToyContext second = bare("snowflake_replace_second");
		second.setWorkerId(19);
		second.setDataCenterId(6);
		second.initialize();
		try {
			SnowflakeIdGenerator.getInstance().getId("t", null, null, null, null, "Long", 19, 0);
			SnowflakeIdWorker newWorker = currentIdWorker();
			assertNotNull(newWorker);
			assertNotSame(oldWorker, newWorker, "必须是新的 SnowflakeIdWorker 实例");
			assertEquals(19L, workerIdOf(newWorker));
			assertEquals(6L, dataCenterIdOf(newWorker));
		} finally {
			second.destroy();
		}
	}

	// ---------- 兄弟 Context 仍存活时持有者先 destroy → 全局跳变(文档化行为) ----------

	@Test
	public void ownerDestroyWhileSiblingAliveJumpsGlobalStaticsToDefault() throws Exception {
		SqlToyContext owner = bare("sibling_jump_owner");
		owner.setFetchSize(55);
		owner.setKeywordSign("`");
		owner.initialize();

		SqlToyContext sibling = bare("sibling_jump_sibling");
		// sibling 不认领 runtimeConstants/keywordSign,但仍存活并依赖全局静态读路径
		sibling.initialize();
		try {
			assertEquals(55, SqlToyConstants.FETCH_SIZE);
			assertEquals("`", SqlToyConstants.keywordSign);

			owner.destroy();

			// 文档化行为:持有者销毁后全局跳回默认,存活 sibling 也会读到默认值
			assertEquals(-1, SqlToyConstants.FETCH_SIZE);
			assertEquals("'", SqlToyConstants.keywordSign);
			assertFalse(owners().contains("runtimeConstants"));
			assertFalse(owners().contains("keywordSign"));
		} finally {
			sibling.destroy();
		}
	}

	// ---------- 并行 init ↔ destroy ----------

	@Test
	public void concurrentInitDestroyDoesNotCorruptOwnershipOrHang() throws Exception {
		int threads = 8;
		int rounds = 20;
		CountDownLatch start = new CountDownLatch(1);
		CountDownLatch done = new CountDownLatch(threads);
		AtomicReference<Throwable> error = new AtomicReference<Throwable>();
		for (int t = 0; t < threads; t++) {
			final int threadNo = t;
			new Thread(() -> {
				try {
					start.await();
					for (int r = 0; r < rounds; r++) {
						SqlToyContext ctx = bare("race_" + threadNo + "_" + r);
						ctx.setFetchSize(100 + threadNo);
						ctx.setReservedWords("w" + threadNo);
						ctx.initialize();
						ctx.destroy();
					}
				} catch (Throwable e) {
					error.compareAndSet(null, e);
				} finally {
					done.countDown();
				}
			}, "static-state-race-" + t).start();
		}
		start.countDown();
		assertTrue(done.await(60, java.util.concurrent.TimeUnit.SECONDS), "并行 init/destroy 超时");
		if (error.get() != null) {
			fail(error.get());
		}
		assertTrue(owners().isEmpty(), "全部 destroy 后不应残留 ownership");
		assertEquals(-1, SqlToyConstants.FETCH_SIZE);
		assertFalse(ReservedWordsUtil.isKeyWord("w0"));
	}

	// ---------- 仅正规 destroy 即可隔离(正文不 clear owners) ----------

	@Test
	public void destroyAloneIsolatesNextContextWithoutManualOwnerClear() throws Exception {
		SqlToyContext first = bare("destroy_alone_first");
		first.setFetchSize(12);
		first.setReservedWords("alone");
		first.initialize();
		first.destroy();
		// 故意不调用 owners().clear()
		assertFalse(owners().contains("runtimeConstants"));
		assertFalse(owners().contains("reservedWords"));

		SqlToyContext second = bare("destroy_alone_second");
		second.setFetchSize(34);
		second.setReservedWords("next");
		second.initialize();
		try {
			assertEquals(34, SqlToyConstants.FETCH_SIZE);
			assertTrue(ReservedWordsUtil.isKeyWord("next"));
			assertFalse(ReservedWordsUtil.isKeyWord("alone"));
		} finally {
			second.destroy();
		}
	}

	// ---------- 负向:空/空白配置不得认领 ----------

	@Test
	public void blankOrEmptyConfigsMustNotClaim() throws Exception {
		SqlToyContext context = bare("negative_blank");
		context.setReservedWords("   ");
		context.setDialectConfig(new HashMap<String, String>());
		context.setDialectReturnPrimaryColumnCase(new IgnoreKeyCaseMap<String, String>());
		context.initialize();
		try {
			assertFalse(owners().contains("reservedWords"));
			assertFalse(owners().contains("dialectConfig"));
			assertFalse(owners().contains("dialectReturnPrimaryColumnCase"));
			assertFalse(owners().contains("runtimeConstants"));
			assertFalse(owners().contains("workerAndDataCenterId"));
		} finally {
			context.destroy();
		}
	}

	@Test
	public void whitespaceOnlyReservedWordsDoesNotBlockLaterRealConfig() throws Exception {
		SqlToyContext blank = bare("negative_rw_blank");
		blank.setReservedWords("\t  ");
		blank.initialize();
		blank.destroy();

		SqlToyContext real = bare("negative_rw_real");
		real.setReservedWords("priority");
		real.initialize();
		try {
			assertTrue(owners().contains("reservedWords"));
			assertTrue(ReservedWordsUtil.isKeyWord("priority"));
		} finally {
			real.destroy();
		}
	}

	// ---------- 复查修复:dialectConfig overlay 可回滚 ----------

	@Test
	public void dialectConfigOverlayRemovedOnDestroy() throws Exception {
		Map<String, String> cfg = new HashMap<String, String>();
		cfg.put("sqltoy.test.overlay.rollback", "alive");
		SqlToyContext owner = bare("overlay_owner");
		owner.setDialectConfig(cfg);
		owner.initialize();
		assertEquals("alive", SqlToyConstants.getKeyValue("sqltoy.test.overlay.rollback"));
		owner.destroy();
		assertNull(SqlToyConstants.getKeyValue("sqltoy.test.overlay.rollback"),
				"destroy 应回滚自定义 overlay,不得永久污染 sqlToyProps");
		assertFalse(owners().contains("dialectConfig"));
	}

	// ---------- 复查修复:initialize 失败须 restore 已写入静态 ----------

	@Test
	public void failedInitAfterStaticWriteRestoresValues() throws Exception {
		SqlToyContext bad = bare("fail_after_write");
		bad.setReservedWords("rollback_word");
		bad.setCacheType("caffeine");
		bad.setTranslateCaffeineManagerClass("org.sagacity.sqltoy.NotExistCaffeineManager");
		assertThrows(Exception.class, bad::initialize);
		assertFalse(owners().contains("reservedWords"));
		assertFalse(ReservedWordsUtil.isKeyWord("rollback_word"),
				"已写入后失败必须 restore,不能只摘 ownership");
	}

	// ---------- 复查修复:懒推算后再显式配置须换 idWorker ----------

	@Test
	public void explicitWorkerAfterLazyEnsureResetsIdWorker() throws Exception {
		SqlToyContext lazy = bare("lazy_then_explicit_lazy");
		lazy.initialize();
		try {
			SnowflakeIdGenerator.getInstance().getId("t", null, null, null, null, "Long", 19, 0);
			SnowflakeIdWorker oldWorker = currentIdWorker();
			assertNotNull(oldWorker);
			assertFalse(owners().contains("workerAndDataCenterId"));

			SqlToyContext explicit = bare("lazy_then_explicit_cfg");
			explicit.setWorkerId(17);
			explicit.setDataCenterId(4);
			explicit.initialize();
			try {
				SnowflakeIdGenerator.getInstance().getId("t", null, null, null, null, "Long", 19, 0);
				SnowflakeIdWorker newWorker = currentIdWorker();
				assertNotNull(newWorker);
				assertNotSame(oldWorker, newWorker);
				assertEquals(17L, workerIdOf(newWorker));
				assertEquals(4L, dataCenterIdOf(newWorker));
			} finally {
				explicit.destroy();
			}
		} finally {
			lazy.destroy();
		}
	}

	// ---------- 复查修复:裸 initialize 填上生产默认日期格式 ----------

	@Test
	public void bareInitFillsDefaultDateFormatsWithoutClaimingRuntimeConstants() throws Exception {
		SqlToyConstants.localDateTimeFormat = null;
		SqlToyConstants.localTimeFormat = null;
		SqlToyContext bareCtx = bare("bare_format_fill");
		bareCtx.initialize();
		try {
			assertFalse(owners().contains("runtimeConstants"));
			assertEquals("yyyy-MM-dd HH:mm:ss", SqlToyConstants.localDateTimeFormat);
			assertEquals("HH:mm:ss", SqlToyConstants.localTimeFormat);
		} finally {
			bareCtx.destroy();
		}
	}
}
