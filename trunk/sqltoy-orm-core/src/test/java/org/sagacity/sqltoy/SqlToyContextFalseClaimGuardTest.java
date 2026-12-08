package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.ReservedWordsUtil;
import org.sagacity.sqltoy.utils.SqlUtil;

/**
 * 第一刀回归:未携带有效配置的 SqlToyContext 不得认领 JVM 级首占权,
 * 以免挡住同 JVM 后续真正配置的上下文。
 */
public class SqlToyContextFalseClaimGuardTest {

	@SuppressWarnings("unchecked")
	private static Set<String> owners() throws Exception {
		Field field = SqlToyContext.class.getDeclaredField("STATIC_STATE_OWNERS");
		field.setAccessible(true);
		return (Set<String>) field.get(null);
	}

	@BeforeEach
	@AfterEach
	public void resetStaticGuards() throws Exception {
		owners().clear();
		ReservedWordsUtil.clear();
		SqlUtil.restoreDefaultSqlInjectionKeyWords();
		DataSourceUtils.dialectMap = new IgnoreKeyCaseMap<String, String>();
		SqlToyConstants.dialectReturnPrimaryColumnCase = new IgnoreKeyCaseMap<String, String>();
		SqlToyConstants.FETCH_SIZE = -1;
		SqlExecuteStat.setDebug(false);
	}

	private static SqlToyContext bareContext(String memName) {
		SqlToyContext context = new SqlToyContext();
		JdbcDataSource dataSource = new JdbcDataSource();
		dataSource.setURL("jdbc:h2:mem:" + memName + ";DB_CLOSE_DELAY=-1");
		dataSource.setUser("sa");
		context.setDefaultDataSource(dataSource);
		return context;
	}

	@Test
	public void emptyContextMustNotClaimGuardedKeys() throws Exception {
		SqlToyContext empty = bareContext("false_claim_empty");
		empty.initialize();
		try {
			assertFalse(owners().contains("reservedWords"));
			assertFalse(owners().contains("workerAndDataCenterId"));
			assertFalse(owners().contains("dialectReturnPrimaryColumnCase"));
			assertFalse(owners().contains("dialectConfig"));
			assertFalse(owners().contains("runtimeConstants"));
		} finally {
			empty.destroy();
		}
	}

	@Test
	public void emptyThenConfiguredReservedWordsCanClaim() throws Exception {
		SqlToyContext empty = bareContext("false_claim_rw_empty");
		empty.initialize();
		empty.destroy();

		SqlToyContext configured = bareContext("false_claim_rw_cfg");
		configured.setReservedWords("level,order");
		configured.initialize();
		try {
			assertTrue(owners().contains("reservedWords"));
			assertTrue(ReservedWordsUtil.isKeyWord("level"));
		} finally {
			configured.destroy();
		}
	}

	@Test
	public void emptyThenConfiguredWorkerCanClaim() throws Exception {
		SqlToyContext empty = bareContext("false_claim_worker_empty");
		empty.initialize();
		empty.destroy();

		SqlToyContext configured = bareContext("false_claim_worker_cfg");
		configured.setWorkerId(7);
		configured.setDataCenterId(3);
		configured.initialize();
		try {
			assertTrue(owners().contains("workerAndDataCenterId"));
			assertEquals(7, SqlToyConstants.WORKER_ID);
			assertEquals(3, SqlToyConstants.DATA_CENTER_ID);
		} finally {
			configured.destroy();
		}
	}

	@Test
	public void emptyThenConfiguredDialectReturnPrimaryCanClaim() throws Exception {
		SqlToyContext empty = bareContext("false_claim_pk_empty");
		empty.initialize();
		empty.destroy();

		IgnoreKeyCaseMap<String, String> cases = new IgnoreKeyCaseMap<String, String>();
		cases.put("oracle", "upper");
		SqlToyContext configured = bareContext("false_claim_pk_cfg");
		configured.setDialectReturnPrimaryColumnCase(cases);
		configured.initialize();
		try {
			assertTrue(owners().contains("dialectReturnPrimaryColumnCase"));
			assertEquals("upper", SqlToyConstants.dialectReturnPrimaryColumnCase.get("oracle"));
		} finally {
			configured.destroy();
		}
	}

	@Test
	public void emptyThenConfiguredDialectConfigCanClaim() throws Exception {
		SqlToyContext empty = bareContext("false_claim_dc_empty");
		empty.initialize();
		empty.destroy();

		Map<String, String> cfg = new HashMap<String, String>();
		cfg.put("sqltoy.test.false.claim.guard", "1");
		SqlToyContext configured = bareContext("false_claim_dc_cfg");
		configured.setDialectConfig(cfg);
		configured.initialize();
		try {
			assertTrue(owners().contains("dialectConfig"));
			assertEquals("1", SqlToyConstants.getKeyValue("sqltoy.test.false.claim.guard"));
		} finally {
			configured.destroy();
		}
	}

	@Test
	public void runtimeConstantsRequireDirtySetter() throws Exception {
		SqlToyContext empty = bareContext("false_claim_rt_empty");
		empty.initialize();
		empty.destroy();
		assertFalse(owners().contains("runtimeConstants"));

		SqlToyContext configured = bareContext("false_claim_rt_cfg");
		configured.setFetchSize(128);
		configured.setDebug(true);
		configured.initialize();
		try {
			assertTrue(owners().contains("runtimeConstants"));
			assertEquals(128, SqlToyConstants.FETCH_SIZE);
		} finally {
			configured.destroy();
		}
	}

	@Test
	public void defaultValuedSettersMustNotClaimRuntimeConstants() throws Exception {
		// Spring/Solon 启动时会把属性默认值也走 setter;仅"值真的变了"才允许置脏,
		// 否则未配置的 context 仍会认领 runtimeConstants,挡住后续真正自定义的 context
		SqlToyContext defaults = bareContext("false_claim_rt_defaults");
		defaults.setFetchSize(-1);
		defaults.setExecuteSqlBlankToNull(true);
		defaults.setRealDialectFirst(false);
		defaults.setDefaultPageSize(10);
		defaults.setLocalDateTimeFormat("yyyy-MM-dd HH:mm:ss");
		defaults.setLocalTimeFormat("HH:mm:ss");
		defaults.setDefaultStatementTimeout(null);
		defaults.setBackslashEscaping(null);
		defaults.setDebug(false);
		defaults.setPrintSqlTimeoutMillis(8000);
		defaults.setSqlFormater(null);
		defaults.setSqlHighlight(false);
		defaults.initialize();
		try {
			assertFalse(owners().contains("runtimeConstants"), "默认值 setter 不得认领 runtimeConstants");
		} finally {
			defaults.destroy();
		}
	}
}
