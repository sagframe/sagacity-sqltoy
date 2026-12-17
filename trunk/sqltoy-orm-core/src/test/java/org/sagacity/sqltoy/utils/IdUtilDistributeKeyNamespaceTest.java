package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.integration.DistributeIdGenerator;

/**
 * @project sagacity-sqltoy
 * @description 分布式id计数key命名空间(distributeIdKeyNamespace)单元测试
 */
public class IdUtilDistributeKeyNamespaceTest {

	// 固定业务日期,避免key断言跨天竞态
	private static final LocalDate BIZ_DATE = LocalDate.of(2026, 12, 3);

	/**
	 * 捕获generateId收到key的桩实现
	 */
	static class CaptureGenerator implements DistributeIdGenerator {
		final List<String> keys = new ArrayList<String>();

		@Override
		public long generateId(String key, int increment, Date expireTime) {
			keys.add(key);
			return keys.size();
		}

		@Override
		public void initialize(AppContext appContext) {
		}
	}

	@AfterEach
	public void restoreStatic() {
		// 静态全局配置必须复位,避免污染同JVM其它测试
		SqlToyConstants.distributeIdKeyNamespace = null;
	}

	@Test
	public void testNamespaceNormalization() {
		// 归一化只在配置生效时(initialize)做一次,运行期getter零加工直读
		assertEquals("", SqlToyConstants.normalizeDistributeIdKeyNamespace(null));
		assertEquals("", SqlToyConstants.normalizeDistributeIdKeyNamespace("   "));
		assertEquals("app1:", SqlToyConstants.normalizeDistributeIdKeyNamespace("app1"));
		assertEquals("app1:", SqlToyConstants.normalizeDistributeIdKeyNamespace(" app1 "));
		// 用户误带的尾部":"不产生连续分隔符
		assertEquals("app1:", SqlToyConstants.normalizeDistributeIdKeyNamespace("app1:"));
		assertEquals("app1:", SqlToyConstants.normalizeDistributeIdKeyNamespace("app1::"));
		assertEquals("app1:", SqlToyConstants.normalizeDistributeIdKeyNamespace(" app1 : "));
		// getter直读静态字段,未配置返回""
		SqlToyConstants.distributeIdKeyNamespace = null;
		assertEquals("", SqlToyConstants.getDistributeIdKeyNamespace());
		SqlToyConstants.distributeIdKeyNamespace = "app1:";
		assertEquals("app1:", SqlToyConstants.getDistributeIdKeyNamespace());
	}

	@Test
	public void testNoNamespaceKeepsLegacyKey() {
		SqlToyConstants.distributeIdKeyNamespace = null;
		CaptureGenerator gen = new CaptureGenerator();
		String id = IdUtil.getId(gen, "t_order", "", null, BIZ_DATE, 30, 8);
		assertEquals("t_order:261203", gen.keys.get(0), "未配置命名空间时key保持历史格式");
		// 返回的主键值=signature(realKey)+流水,不含表名
		assertTrue(id.startsWith("261203"), "返回id应以业务日期开头: " + id);
	}

	@Test
	public void testColonOnlyNamespaceEqualsNoNamespace() {
		// 纯冒号归一化后为空,等价于未配置,不得产生"::"分隔或空命名空间
		assertEquals("", SqlToyConstants.normalizeDistributeIdKeyNamespace(":"));
		assertEquals("", SqlToyConstants.normalizeDistributeIdKeyNamespace("::"));
		assertEquals("", SqlToyConstants.normalizeDistributeIdKeyNamespace(" : "));
		SqlToyConstants.distributeIdKeyNamespace = SqlToyConstants.normalizeDistributeIdKeyNamespace(":");
		CaptureGenerator gen = new CaptureGenerator();
		IdUtil.getId(gen, "t_order", "", null, BIZ_DATE, 30, 8);
		assertEquals("t_order:261203", gen.keys.get(0), "冒号命名空间归一化为空后应保持历史key");
	}

	@Test
	public void testBlankNamespaceEqualsNoNamespace() {
		// 空白输入归一化后为"",静态字段落""等价于未配置
		SqlToyConstants.distributeIdKeyNamespace = SqlToyConstants.normalizeDistributeIdKeyNamespace("   ");
		CaptureGenerator gen = new CaptureGenerator();
		IdUtil.getId(gen, "t_order", "", null, BIZ_DATE, 30, 8);
		assertEquals("t_order:261203", gen.keys.get(0), "空白命名空间等价于未配置");
	}

	@Test
	public void testNamespaceAppliedOnTableKey() {
		SqlToyConstants.distributeIdKeyNamespace = SqlToyConstants.normalizeDistributeIdKeyNamespace("app1");
		CaptureGenerator gen = new CaptureGenerator();
		IdUtil.getId(gen, "t_order", "", null, BIZ_DATE, 30, 8);
		assertEquals("app1:t_order:261203", gen.keys.get(0));
	}

	@Test
	public void testNamespaceAppliedOnSignatureOnlyKey() {
		// tableName为null时key直接取signature,length<=8保证不自动拼业务日期
		SqlToyConstants.distributeIdKeyNamespace = SqlToyConstants.normalizeDistributeIdKeyNamespace("app1");
		CaptureGenerator gen = new CaptureGenerator();
		IdUtil.getId(gen, null, "SEQ_A", null, BIZ_DATE, 8, 4);
		assertEquals("app1:SEQ_A", gen.keys.get(0));
	}

	@Test
	public void testNamespaceWithTrailingColonNoDoubleSeparator() {
		SqlToyConstants.distributeIdKeyNamespace = SqlToyConstants.normalizeDistributeIdKeyNamespace("app1:");
		CaptureGenerator gen = new CaptureGenerator();
		IdUtil.getId(gen, "t_order", "", null, BIZ_DATE, 30, 8);
		assertEquals("app1:t_order:261203", gen.keys.get(0), "用户自带尾部:不应产生连续分隔符");
	}

	@Test
	public void testDifferentNamespaceIsolatesSameTable() {
		// 命名空间的核心目的:不同应用各自命名空间下同名表计数器相互隔离
		CaptureGenerator genApp1 = new CaptureGenerator();
		SqlToyConstants.distributeIdKeyNamespace = SqlToyConstants.normalizeDistributeIdKeyNamespace("app1");
		IdUtil.getId(genApp1, "t_order", "", null, BIZ_DATE, 30, 8);
		CaptureGenerator genApp2 = new CaptureGenerator();
		SqlToyConstants.distributeIdKeyNamespace = SqlToyConstants.normalizeDistributeIdKeyNamespace("app2");
		IdUtil.getId(genApp2, "t_order", "", null, BIZ_DATE, 30, 8);
		assertEquals("app1:t_order:261203", genApp1.keys.get(0));
		assertEquals("app2:t_order:261203", genApp2.keys.get(0));
	}
}