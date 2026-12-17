package org.sagacity.sqltoy.configure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * sql 资源名还原(scanResources):名字必须与真实 entry 名/文件路径逐字一致,否则 core 按名加载取不到资源、
 * SQL 与翻译配置静默丢失。translateConfig 在 JVM 常态也走此方法,不止 native。
 * <p>
 * 两个分支编码来源不同故还原口径不同:jar 侧 Spring 的 ResourceUtils.toRelativeURL 只把 '#' 编成 %23、
 * 其余原样,且 '?' 被 java.net.URL 当 query;file 侧 File.toURI().toURL() 按 URI 规则转义空格/[]{}^% 等。
 * <p>
 * 覆盖维度:entry 名刁钻字符(含 Windows 文件名非法的 ? | : ")、jar 存放路径含空格/中文/中文+空格/字面 %20/#/[]、
 * classes 根目录含空格/中文、多 jar 同前缀、单文件配置形态、translateConfig 的 *.xml 后缀、entry 名内含 "!/"。
 * 判据统一为"还原名与真实名逐字一致"且"按该名能取到资源"
 */
public class SqltoyAutoConfigurationResourceNameTest {

	private static final String[] JAR_NAMES = { "normal.sql.xml", "a b.sql.xml", "中文.sql.xml", "x[y].sql.xml",
			"q?name.sql.xml", "h#ash.sql.xml", "p%cent.sql.xml", "a+b.sql.xml", "c=d.sql.xml", "e&f.sql.xml",
			"g:h.sql.xml", "i~j.sql.xml", "k'l.sql.xml", "lit%20space.sql.xml", "lit%23hash.sql.xml",
			"lit%2E.sql.xml", "brace{a}.sql.xml", "pipe|a.sql.xml", "caret^a.sql.xml", "quote\"a.sql.xml",
			"😀emoji.sql.xml", "éàü.sql.xml", "кириллица.sql.xml", " leading.sql.xml", "trailing .sql.xml",
			"pct%%.sql.xml", "end%.sql.xml", "sub/deep/nested.sql.xml", "sub/deep/中文 嵌套.sql.xml" };

	private static final String[] FILE_NAMES = { "normal.sql.xml", "a b.sql.xml", "中文.sql.xml", "x[y].sql.xml",
			"h#ash.sql.xml", "p%cent.sql.xml", "a+b.sql.xml", "c=d.sql.xml", "e&f.sql.xml", "i~j.sql.xml",
			"k'l.sql.xml", "lit%20space.sql.xml", "lit%23hash.sql.xml", "lit%2E.sql.xml", "brace{a}.sql.xml",
			"caret^a.sql.xml", "😀emoji.sql.xml", "éàü.sql.xml", "кириллица.sql.xml", " leading.sql.xml",
			"trailing .sql.xml", "pct%%.sql.xml", "end%.sql.xml" };

	/** jar 存放路径与 classes 根目录的刁钻形态(均为 Windows 合法目录名) */
	private static final String[] TRICKY_DIRS = { "dir with space", "中文目录", "中文 目录", "lit%20dir", "dir#hash",
			"dir[x]{y}", "dir'quote", "dir&amp", "dir+plus=eq", "😀emoji目录" };

	@TempDir
	Path tempDir;

	private static PathMatchingResourcePatternResolver resolver(ClassLoader cl) {
		// jre8同步适配:Spring5的PathMatchingResourcePatternResolver无setUseCaches(Spring6.1新增),
		// jar句柄由URLClassLoader关闭释放,@TempDir清理依赖其先行关闭
		return new PathMatchingResourcePatternResolver(cl);
	}

	private static List<String> scan(PathMatchingResourcePatternResolver resolver, String dir, String suffix)
			throws Exception {
		SqltoyAutoConfiguration config = new SqltoyAutoConfiguration();
		Field field = SqltoyAutoConfiguration.class.getDeclaredField("resourcePatternResolver");
		field.setAccessible(true);
		field.set(config, resolver);
		Method method = SqltoyAutoConfiguration.class.getDeclaredMethod("scanResources", List.class, String.class,
				String.class, String.class);
		method.setAccessible(true);
		List<String> resList = new ArrayList<>();
		method.invoke(config, resList, dir, suffix, "UTF-8");
		return resList;
	}

	private static Path writeJar(Path jar, String prefix, String[] names) throws Exception {
		Files.createDirectories(jar.getParent());
		try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jar))) {
			jos.putNextEntry(new JarEntry(prefix + "/"));
			jos.closeEntry();
			jos.putNextEntry(new JarEntry(prefix + "/sub/"));
			jos.closeEntry();
			jos.putNextEntry(new JarEntry(prefix + "/sub/deep/"));
			jos.closeEntry();
			for (String name : names) {
				jos.putNextEntry(new JarEntry(prefix + "/" + name));
				jos.write("<sqltoy/>".getBytes(StandardCharsets.UTF_8));
				jos.closeEntry();
			}
		}
		return jar;
	}

	private static Set<String> expectedJarNames(String prefix, String[] names) {
		Set<String> expected = new HashSet<>();
		for (String name : names) {
			expected.add(prefix + "/" + name);
		}
		return expected;
	}

	private static void assertAllLoadable(ClassLoader cl, List<String> found) {
		for (String name : found) {
			assertNotNull(cl.getResource(name), "按还原出的名字应能取到资源: " + name);
		}
	}

	/**
	 * jre8同步适配:Spring 5.3(Boot2线)的 UrlResource.createRelativeURL 对 jar 内 entry 名/存放路径含
	 * 空格 ? # % 等字符无法构造合法相对URL(Spring 6.1起修复),目录枚举类用例按Spring版本守卫;
	 * 单文件直取形态不走该路径,不受影响继续执行
	 */
	static boolean springBelowSixOne() {
		try {
			String v = org.springframework.core.SpringVersion.getVersion();
			if (v == null) {
				return true;
			}
			String[] parts = v.split("\\.");
			int major = Integer.parseInt(parts[0]);
			int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
			return major < 6 || (major == 6 && minor < 1);
		} catch (Throwable e) {
			return true;
		}
	}

	@Test
	@org.junit.jupiter.api.condition.DisabledIf(value = "springBelowSixOne",
			disabledReason = "Spring 5.3 UrlResource 对含空格/?/#/%的 entry 名无法构造相对URL(Spring 6.1修复),本线(Boot2/Spring 5.3)按版本守卫跳过")
	public void jarEntryNamesAreRestoredExactly() throws Exception {
		Path jar = writeJar(tempDir.resolve("tricky.jar"), "jarres", JAR_NAMES);
		try (URLClassLoader cl = new URLClassLoader(new URL[] { jar.toUri().toURL() }, getClass().getClassLoader())) {
			List<String> found = scan(resolver(cl), "classpath:jarres", "*.sql.xml");
			assertEquals(expectedJarNames("jarres", JAR_NAMES), new HashSet<>(found), "jar entry 名须与真实 entry 名逐字一致");
			assertAllLoadable(cl, found);
		}
	}

	@Test
	@org.junit.jupiter.api.condition.DisabledIf(value = "springBelowSixOne",
			disabledReason = "Spring 5.3 UrlResource 对含空格/?/#/%的 jar 存放路径无法构造相对URL(Spring 6.1修复),本线按版本守卫跳过")
	public void jarLocatedInTrickyDirectory() throws Exception {
		for (String dirName : TRICKY_DIRS) {
			Path jar = writeJar(tempDir.resolve(dirName).resolve("tricky.jar"), "jarres", JAR_NAMES);
			try (URLClassLoader cl = new URLClassLoader(new URL[] { jar.toUri().toURL() }, getClass().getClassLoader())) {
				List<String> found = scan(resolver(cl), "classpath:jarres", "*.sql.xml");
				assertEquals(expectedJarNames("jarres", JAR_NAMES), new HashSet<>(found), "jar 存放路径=[" + dirName + "]");
				assertAllLoadable(cl, found);
			}
		}
	}

	@Test
	public void classesRootInTrickyDirectory() throws Exception {
		for (String dirName : TRICKY_DIRS) {
			Path root = tempDir.resolve(dirName);
			Path dir = root.resolve("fileres");
			Files.createDirectories(dir);
			Set<File> expected = new HashSet<>();
			for (String name : FILE_NAMES) {
				Path file = dir.resolve(name);
				Files.write(file, "<sqltoy/>".getBytes(StandardCharsets.UTF_8));
				expected.add(file.toAbsolutePath().toFile());
			}
			try (URLClassLoader cl = new URLClassLoader(new URL[] { root.toUri().toURL() }, getClass().getClassLoader())) {
				List<String> found = scan(resolver(cl), "classpath:fileres", "*.sql.xml");
				assertEquals(FILE_NAMES.length, found.size(), "classes 根目录=[" + dirName + "] 内每个文件都应被扫到");
				Set<File> actual = new HashSet<>();
				for (String name : found) {
					File file = new File(name);
					assertTrue(file.isFile(), "还原出的路径应指向真实文件: " + name);
					actual.add(file.getAbsoluteFile());
				}
				assertEquals(expected, actual, "classes 根目录=[" + dirName + "] 文件路径须逐一对应");
			}
		}
	}

	@Test
	public void multipleJarsWithSamePrefixAreAllScanned() throws Exception {
		Path jarA = writeJar(tempDir.resolve("a with space").resolve("a.jar"), "jarres",
				new String[] { "中文.sql.xml", "a b.sql.xml", "q?name.sql.xml" });
		Path jarB = writeJar(tempDir.resolve("中文 目录").resolve("b.jar"), "jarres",
				new String[] { "lit%20space.sql.xml", "x[y].sql.xml", "h#ash.sql.xml" });
		try (URLClassLoader cl = new URLClassLoader(new URL[] { jarA.toUri().toURL(), jarB.toUri().toURL() },
				getClass().getClassLoader())) {
			List<String> found = scan(resolver(cl), "classpath:jarres", "*.sql.xml");
			Set<String> expected = new HashSet<>();
			expected.add("jarres/中文.sql.xml");
			expected.add("jarres/a b.sql.xml");
			expected.add("jarres/q?name.sql.xml");
			expected.add("jarres/lit%20space.sql.xml");
			expected.add("jarres/x[y].sql.xml");
			expected.add("jarres/h#ash.sql.xml");
			assertEquals(expected, new HashSet<>(found), "两个 jar 的同前缀资源都应被扫到");
			assertAllLoadable(cl, found);
		}
	}

	@Test
	public void singleFileFormWithTrickyName() throws Exception {
		Path jar = writeJar(tempDir.resolve("中文 目录").resolve("single.jar"), "jarres", JAR_NAMES);
		try (URLClassLoader cl = new URLClassLoader(new URL[] { jar.toUri().toURL() }, getClass().getClassLoader())) {
			for (String name : JAR_NAMES) {
				List<String> found = scan(resolver(cl), "classpath:jarres/" + name, "*.sql.xml");
				assertEquals(Arrays.asList("jarres/" + name), found, "单文件形态须原样命中: " + name);
				assertAllLoadable(cl, found);
			}
		}
	}

	@Test
	public void translateConfigSuffixIsSameCaliber() throws Exception {
		String[] names = { "中文.xml", "a b.xml", "lit%20space.xml", "h#ash.xml", "x[y].xml" };
		Path jar = writeJar(tempDir.resolve("中文 目录").resolve("translate.jar"), "trans", names);
		try (URLClassLoader cl = new URLClassLoader(new URL[] { jar.toUri().toURL() }, getClass().getClassLoader())) {
			List<String> found = scan(resolver(cl), "classpath:trans", "*.xml");
			assertEquals(expectedJarNames("trans", names), new HashSet<>(found), "translateConfig 的 *.xml 后缀同口径");
			assertAllLoadable(cl, found);
		}
	}

	@Test
	public void nestedBootFatJarFileFormsKeepEntryName() throws Exception {
		// 真实胖 jar 内实测(PropertiesLauncher + LaunchedClassLoader)抓到的 getFile() 形态:
		// 协议仍是 jar,外层分隔符是 "/!"、内层才是 "!/",按第一个 "!/" 切分恰好命中 entry 边界;
		// 用 lastIndexOf 会在多层嵌套时切错。此处直接喂真实 URL 串,不经 JDK URL 构造器
		// (它会把 # 拆成 ref、? 拆成 query,与胖 jar 内实际形态不符)
		Path jar = writeJar(tempDir.resolve("nested").resolve("inner.jar"), "jarres", JAR_NAMES);
		try (URLClassLoader cl = new URLClassLoader(new URL[] { jar.toUri().toURL() }, getClass().getClassLoader())) {
			for (String name : JAR_NAMES) {
				String libForm = "nested:/D:/app/aot-verify-spring.jar/!BOOT-INF/lib/inner.jar!/jarres/" + name;
				assertEquals("jarres/" + name, SqltoyAutoConfiguration.jarEntryName(libForm, cl),
						"BOOT-INF/lib 嵌套形态: " + name);
			}
		}
		Path classesJar = writeJar(tempDir.resolve("nested").resolve("classes.jar"), "sqltoy", FILE_NAMES);
		try (URLClassLoader cl = new URLClassLoader(new URL[] { classesJar.toUri().toURL() },
				getClass().getClassLoader())) {
			for (String name : FILE_NAMES) {
				String classesForm = "nested:/D:/app/aot-verify-spring.jar/!BOOT-INF/classes/!/sqltoy/" + name;
				assertEquals("sqltoy/" + name, SqltoyAutoConfiguration.jarEntryName(classesForm, cl),
						"BOOT-INF/classes 嵌套形态: " + name);
			}
		}
	}

	@Test
	public void entryNameContainingJarSeparator() throws Exception {
		// entry 名自身含 "!/":jar URL 形如 jar:file:/x.jar!/jarres/a!/b.sql.xml,
		// 须按第一个 "!/" 切分(Spring 解析 root 同口径),按最后一个会切掉 entry 前半段
		String[] names = { "a!/b.sql.xml", "中文!/嵌套.sql.xml" };
		Path jar = writeJar(tempDir.resolve("sep").resolve("sep.jar"), "jarres", names);
		try (URLClassLoader cl = new URLClassLoader(new URL[] { jar.toUri().toURL() }, getClass().getClassLoader())) {
			List<String> found = scan(resolver(cl), "classpath:jarres", "*.sql.xml");
			assertEquals(expectedJarNames("jarres", names), new HashSet<>(found), "entry 名内含 !/ 时不得切错");
			assertAllLoadable(cl, found);
		}
	}
}