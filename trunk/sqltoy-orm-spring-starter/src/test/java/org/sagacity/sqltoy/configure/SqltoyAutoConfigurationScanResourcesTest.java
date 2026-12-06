package org.sagacity.sqltoy.configure;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * native 运行期 sql 资源扫描口径:core SqlResourceScanner 以 .sql.xml 结尾判定单文件并原样加载,
 * scanResources 若把单文件也补成目录通配,native 下会漏掉该文件(非 native 走 core 扫描不受影响)
 */
public class SqltoyAutoConfigurationScanResourcesTest {

	private static List<String> scan(String dir) throws Exception {
		SqltoyAutoConfiguration config = new SqltoyAutoConfiguration();
		Field field = SqltoyAutoConfiguration.class.getDeclaredField("resourcePatternResolver");
		field.setAccessible(true);
		field.set(config, new PathMatchingResourcePatternResolver());
		Method method = SqltoyAutoConfiguration.class.getDeclaredMethod("scanResources", List.class, String.class,
				String.class, String.class);
		method.setAccessible(true);
		List<String> resList = new ArrayList<>();
		method.invoke(config, resList, dir, "*.sql.xml", "UTF-8");
		return resList;
	}

	private static boolean foundSingleFile(List<String> paths) {
		return paths.stream().anyMatch(path -> path.replace('\\', '/').endsWith("aot-single/single.sql.xml"));
	}

	@Test
	public void singleFileSqlResourcesDirIsScanned() throws Exception {
		List<String> found = scan("classpath:aot-single/single.sql.xml");
		assertTrue(foundSingleFile(found), "单文件形态应被扫到,实际: " + found);
	}

	@Test
	public void directorySqlResourcesDirStillScanned() throws Exception {
		List<String> found = scan("classpath:aot-single");
		assertTrue(foundSingleFile(found), "目录形态仍应扫到该文件,实际: " + found);
	}
}