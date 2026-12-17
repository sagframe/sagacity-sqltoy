package org.sagacity.sqltoy.translate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.translate.model.CheckerConfigModel;
import org.sagacity.sqltoy.translate.model.DefaultConfig;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;

/**
 * 回归测试：缓存翻译sql加载期清注释所用的字面量反斜杠转义口径须随backslashEscaping开关
 * 修复前固定传false：开启backslashEscaping=true(mysql系)后，翻译sql里的'it\'s'仍按标准口径配对，
 * 其后带撇号的 -- 注释未被剔除，压成单行后下一行的 and status=1 被注释吞掉
 */
public class TranslateConfigBackslashEscapeTest {
	private static final String CONFIG = "classpath:translate/backslash-escape-translate.xml";

	// 文件内第1、2个sql-translate的sqlId(见TranslateConfigParse: s_trans_cache_ + fileIndex + "_0" + index)
	private static final String MYSQL_STYLE_SQLID = "s_trans_cache_1_01";

	private static final String STANDARD_STYLE_SQLID = "s_trans_cache_1_02";

	private static final String MYSQL_STYLE_EXPECTED = "select code, name from sys_dict where type='it\\'s' and lang='zh' and status=1";

	private static final String STANDARD_STYLE_EXPECTED = "select * from files where path='C:\\dir\\' and name='x' and id=1";

	private Boolean jvmEscaping;

	@BeforeEach
	public void saveJvmSwitch() {
		jvmEscaping = SqlToyConstants.backslashEscaping;
	}

	@AfterEach
	public void restoreJvmSwitch() {
		SqlToyConstants.backslashEscaping = jvmEscaping;
	}

	@Test
	public void contextSwitchOnStripsCommentAfterEscapedQuote() throws Exception {
		// 模拟首次启动：translateManager.initialize先于运行期常量认领，JVM级开关此刻仍为null，
		// 只能从上下文自身配置读到开关(仅依赖isBackslashEscapeDialect时读不到，等同于未修复)
		SqlToyConstants.backslashEscaping = null;
		assertEquals(MYSQL_STYLE_EXPECTED, parsedSql(Boolean.TRUE, MYSQL_STYLE_SQLID));
	}

	@Test
	public void unconfiguredContextKeepsStandardSqlConvention() throws Exception {
		// 未显式配置时保持修复前口径(反斜杠为普通字符)，标准SQL的翻译sql行为不变
		SqlToyConstants.backslashEscaping = null;
		assertEquals(STANDARD_STYLE_EXPECTED, parsedSql(null, STANDARD_STYLE_SQLID));
	}

	@Test
	public void jvmSwitchTakesPriorityOverContext() throws Exception {
		// 已初始化的JVM：JVM级开关(首占)与运行期主sql解析一致，优先于当前上下文的配置
		SqlToyConstants.backslashEscaping = Boolean.TRUE;
		assertEquals(MYSQL_STYLE_EXPECTED, parsedSql(Boolean.FALSE, MYSQL_STYLE_SQLID));
		SqlToyConstants.backslashEscaping = Boolean.FALSE;
		assertEquals(STANDARD_STYLE_EXPECTED, parsedSql(Boolean.TRUE, STANDARD_STYLE_SQLID));
	}

	private static String parsedSql(Boolean contextEscaping, String sqlId) throws Exception {
		SqlToyContext sqlToyContext = new SqlToyContext();
		sqlToyContext.setBackslashEscaping(contextEscaping);
		DefaultConfig defaultConfig = TranslateConfigParse.parseTranslateConfig(sqlToyContext,
				new IgnoreKeyCaseMap<String, TranslateConfigModel>(), new CopyOnWriteArrayList<CheckerConfigModel>(),
				CONFIG, false, "UTF-8");
		assertEquals(Boolean.TRUE, defaultConfig.isUseCache(), "翻译配置未加载");
		SqlToyConfig sqlToyConfig = sqlToyContext.getSqlToyConfig(sqlId);
		assertNotNull(sqlToyConfig, "未登记缓存翻译sql:" + sqlId);
		return sqlToyConfig.getSql(null);
	}
}
