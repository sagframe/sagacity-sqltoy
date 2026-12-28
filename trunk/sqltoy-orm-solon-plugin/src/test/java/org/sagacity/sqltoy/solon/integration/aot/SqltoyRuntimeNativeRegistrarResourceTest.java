package org.sagacity.sqltoy.solon.integration.aot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.noear.solon.aot.RuntimeNativeMetadata;
import org.noear.solon.aot.hint.ResourceHint;
import org.sagacity.sqltoy.solon.configure.SqlToyContextProperties;

/**
 * Solon AOT sql 资源登记口径:core SqlResourceScanner 以 .sql.xml 结尾判定单文件并原样加载,
 * 构建期补目录通配会让 native 漏掉该文件
 */
public class SqltoyRuntimeNativeRegistrarResourceTest {

	private static Set<String> patternsFor(String sqlResourcesDir) throws Exception {
		SqlToyContextProperties properties = new SqlToyContextProperties();
		properties.setSqlResourcesDir(sqlResourcesDir);
		RuntimeNativeMetadata metadata = new RuntimeNativeMetadata();
		Method method = SqltoyRuntimeNativeRegistrar.class.getDeclaredMethod("registerConfiguredResources",
				RuntimeNativeMetadata.class, SqlToyContextProperties.class);
		method.setAccessible(true);
		method.invoke(new SqltoyRuntimeNativeRegistrar(), metadata, properties);
		return metadata.getIncludes().stream().map(ResourceHint::getPattern).collect(Collectors.toSet());
	}

	@Test
	public void singleFileIsRegisteredAsFileNotDirectory() throws Exception {
		Set<String> patterns = patternsFor("classpath:mapper/single.sql.xml，classpath:mapper");
		assertTrue(patterns.contains("mapper/single\\.sql\\.xml"), "单文件应原样登记(正则 quote): " + patterns);
		assertFalse(patterns.contains("mapper/single\\.sql\\.xml/.*"), "单文件不得补目录通配: " + patterns);
		assertTrue(patterns.contains("mapper/.*"), "目录形态仍须补通配: " + patterns);
	}

	/**
	 * solon 的资源 pattern 是正则:真实资源名里的 [ ] { } ? + 等必须被 quote, 否则 x[y]
	 * 成字符类静默匹配错名、brace{a} 是非法量词致 native 构建失败
	 */
	@Test
	public void trickyNamesAreQuotedAndMatchExactly() throws Exception {
		String[] names = { "x[y].sql.xml", "brace{a}.sql.xml", "q?name.sql.xml", "a+b.sql.xml", "中文 单文件.sql.xml",
				"lit%20space.sql.xml", "h#ash.sql.xml", "caret^a.sql.xml", "pipe|a.sql.xml", "paren(a).sql.xml" };
		for (String name : names) {
			Set<String> patterns = patternsFor("classpath:single/" + name);
			String pattern = patterns.stream().filter(p -> p.contains("single/")).findFirst().orElse(null);
			assertNotNull(pattern, "未登记: " + name);
			// 不得用 \Q...\E:SolonAotProcessor 按首个 '/' 切分"目录 + 尾部正则"后 \E 会脱离 \Q 语法错
			assertFalse(pattern.contains("\\E"), "字面路径不得用 \\Q...\\E 形态: " + pattern);
			assertTrue(Pattern.compile(pattern).matcher("single/" + name).matches(), "须命中真实资源名: " + name);
		}
		// 字符类误匹配:x[y] 未 quote 时会命中 single/xy.sql.xml
		Set<String> patterns = patternsFor("classpath:single/x[y].sql.xml");
		String pattern = patterns.stream().filter(p -> p.contains("single/")).findFirst().orElseThrow();
		assertFalse(Pattern.compile(pattern).matcher("single/xy.sql.xml").matches(), "不得误匹配字符类展开名");
		// 目录名含元字符同样须 quote 后再补通配
		Set<String> dirPatterns = patternsFor("classpath:sqltoy[1]");
		String dirPattern = dirPatterns.stream().filter(p -> p.contains("sqltoy")).findFirst().orElseThrow();
		assertTrue(Pattern.compile(dirPattern).matcher("sqltoy[1]/a.sql.xml").matches(),
				"目录名元字符须 quote: " + dirPattern);
	}
}