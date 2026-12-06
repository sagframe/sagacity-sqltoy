package org.sagacity.sqltoy.solon.integration;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.solon.configure.SqlToyContextProperties;

/**
 * native 运行期 sql 资源扫描口径:core SqlResourceScanner 以 .sql.xml 结尾判定单文件并原样加载,
 * scanResources 若把单文件也补成目录通配,native 下会漏掉该文件
 */
public class SqlToyContextBuilderScanResourcesTest {

	private static List<String> scan(String dir) throws Exception {
		SqlToyContextBuilder builder = new SqlToyContextBuilder(new SqlToyContextProperties(), null);
		Method method = SqlToyContextBuilder.class.getDeclaredMethod("scanResources", List.class, String.class,
				String.class);
		method.setAccessible(true);
		List<String> resList = new ArrayList<>();
		method.invoke(builder, resList, dir, "**\\.sql\\.xml");
		return resList;
	}

	private static boolean foundHelloWorld(List<String> paths) {
		return paths.stream()
				.anyMatch(path -> path.replace('\\', '/').endsWith("mapper/sqltoy-helloworld.sql.xml"));
	}

	@Test
	public void singleFileSqlResourcesDirIsScanned() throws Exception {
		List<String> found = scan("mapper/sqltoy-helloworld.sql.xml");
		assertTrue(foundHelloWorld(found), "单文件形态应被扫到,实际: " + found);
	}

	@Test
	public void directorySqlResourcesDirStillScanned() throws Exception {
		List<String> found = scan("mapper");
		assertTrue(foundHelloWorld(found), "目录形态仍应扫到该文件,实际: " + found);
	}
}