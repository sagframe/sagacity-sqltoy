package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.jboss.jandex.IndexView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.quarkus.deployment.ApplicationArchive;
import io.quarkus.deployment.builditem.ApplicationArchivesBuildItem;
import io.quarkus.maven.dependency.ArtifactKey;
import io.quarkus.maven.dependency.ResolvedDependency;
import io.quarkus.paths.OpenPathTree;
import io.quarkus.paths.PathCollection;
import io.quarkus.paths.PathList;

/**
 * @project sagacity-sqltoy
 * @description 构建期翻译配置展开回归:jar 内单文件配置须按 entry 名精确命中(此前前缀补斜杠导致漏展开,
 *              native 下翻译配置静默丢失);jar 目录按前缀匹配;文件目录仅单层,与 core
 *              TranslateConfigParse.getTranslateFiles 的运行期解析口径一致。
 *              sql.xml 展开回归:jar 内 entry 名含空格/#/%/?/[]/中文时须还原为真实 entry 名(此前被登记成
 *              百分号编码名,native 镜像内静默缺失);未经转义直接拼入的字面字符按原样保留,不得被丢弃
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
public class SqlToyResourceExpansionTest {

	@TempDir
	Path tempDir;

	@Test
	public void singleFileTranslateConfigInsideJarIsExpanded() throws Exception {
		Path jar = buildJar("dict-translate.xml", "translates/a-translate.xml", "translates/readme.txt");
		List<String> result = expandWithJar(jar, "classpath:dict-translate.xml");
		assertEquals(List.of("dict-translate.xml"), result, "jar 内单文件翻译配置应被精确展开");
	}

	@Test
	public void directoryTranslateConfigInsideJarIsExpanded() throws Exception {
		Path jar = buildJar("dict-translate.xml", "translates/a-translate.xml", "translates/nested/b-translate.xml",
				"translates/readme.txt");
		List<String> result = expandWithJar(jar, "classpath:translates");
		assertEquals(List.of("translates/a-translate.xml", "translates/nested/b-translate.xml"), result,
				"jar 目录配置应展开其下全部翻译配置文件(不含非翻译文件)");
	}

	@Test
	public void fileDirectoryExpandsSingleLevelLikeCore() throws Exception {
		Path root = Files.createDirectories(tempDir.resolve("classes"));
		Files.writeString(root.resolve("top-translate.xml"), "<sqltoy-translate/>");
		Path nested = Files.createDirectories(root.resolve("nested"));
		Files.writeString(nested.resolve("deep-translate.xml"), "<sqltoy-translate/>");
		SqlToyResourceExpansion expansion = new SqlToyResourceExpansion(archives(root));
		List<String> result = expansion.expandTranslateConfigResources(root.toAbsolutePath().toString());
		assertEquals(List.of("top-translate.xml"), result, "文件目录仅单层展开,与 core 运行期口径一致");
	}

	@Test
	public void sqlXmlEntriesWithSpecialCharactersInsideJarExpandToRealEntryNames() throws Exception {
		List<String> entries = List.of("sqltoy-special/staff.sql.xml", "sqltoy-special/my file.sql.xml",
				"sqltoy-special/hash#tag.sql.xml", "sqltoy-special/percent%20encoded.sql.xml",
				"sqltoy-special/question?mark.sql.xml", "sqltoy-special/plus+sign.sql.xml",
				"sqltoy-special/[demo]staff.sql.xml", "sqltoy-special/中文文件.sql.xml");
		Path jar = buildJar(entries.toArray(new String[0]));
		// 目录形态与 Ant 通配形态走 core 的两条扫描分支,展开结果都须是真实 entry 名
		for (String resourcesDir : List.of("classpath*:sqltoy-special", "classpath*:sqltoy-special/**/*.sql.xml")) {
			List<String> result = expandSqlXmlWithJar(jar, resourcesDir);
			assertEquals(new TreeSet<>(entries), new TreeSet<>(result),
					"jar 内 entry 名含空格/#/%/?/[]/中文时须还原为真实 entry 名: " + resourcesDir);
		}
	}

	@Test
	public void jarUrlWithUnescapedLiteralCharactersKeepsEntryName() throws Exception {
		SqlToyResourceExpansion expansion = new SqlToyResourceExpansion(archives());
		String root = "jar:" + tempDir.resolve("probe.jar").toUri() + "!/";
		// 未经转义直接拼入的字面字符:本身已是明文,不是合法 URI 也不能被丢弃(与修复前行为一致)
		assertEquals("sqltoy-special/[demo]staff.sql.xml",
				expansion.toResourceName(new URL(root + "sqltoy-special/[demo]staff.sql.xml")));
		assertEquals("sqltoy-special/my file.sql.xml",
				expansion.toResourceName(new URL(root + "sqltoy-special/my file.sql.xml")));
		// 畸形 % 序列(非 %xx)同样是明文
		assertEquals("sqltoy-special/100%done.sql.xml",
				expansion.toResourceName(new URL(root + "sqltoy-special/100%done.sql.xml")));
		// entry 含冒号被 URI 解析成 scheme 时取不到 path,按原样返回
		assertEquals("a:b.sql.xml", expansion.toResourceName(new URL(root + "a:b.sql.xml")));
	}

	private List<String> expandWithJar(Path jar, String spec) throws Exception {
		ClassLoader original = Thread.currentThread().getContextClassLoader();
		try (URLClassLoader loader = new URLClassLoader(new URL[] { jar.toUri().toURL() }, original)) {
			Thread.currentThread().setContextClassLoader(loader);
			return new SqlToyResourceExpansion(archives()).expandTranslateConfigResources(spec);
		} finally {
			Thread.currentThread().setContextClassLoader(original);
		}
	}

	private List<String> expandSqlXmlWithJar(Path jar, String resourcesDir) throws Exception {
		ClassLoader original = Thread.currentThread().getContextClassLoader();
		try (URLClassLoader loader = new URLClassLoader(new URL[] { jar.toUri().toURL() }, original)) {
			Thread.currentThread().setContextClassLoader(loader);
			List<String> result = new SqlToyResourceExpansion(archives()).expandSqlXmlResources(resourcesDir, List.of());
			for (String resourceName : result) {
				assertNotNull(loader.getResource(resourceName),
						"展开出的资源名须能按真实 entry 名定位到 jar 内资源: " + resourceName);
			}
			return result;
		} finally {
			Thread.currentThread().setContextClassLoader(original);
		}
	}

	private Path buildJar(String... entries) throws Exception {
		Path jar = tempDir.resolve("translate-" + System.nanoTime() + ".jar");
		Set<String> dirs = new LinkedHashSet<>();
		for (String entry : entries) {
			int slash = entry.lastIndexOf('/');
			if (slash > 0) {
				dirs.add(entry.substring(0, slash + 1));
			}
		}
		try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
			for (String dir : dirs) {
				out.putNextEntry(new JarEntry(dir));
				out.closeEntry();
			}
			for (String entry : entries) {
				out.putNextEntry(new JarEntry(entry));
				out.write("<sqltoy-translate/>".getBytes(StandardCharsets.UTF_8));
				out.closeEntry();
			}
		}
		return jar;
	}

	private static ApplicationArchivesBuildItem archives(Path... roots) {
		ApplicationArchive archive = new ApplicationArchive() {
			@Override
			public IndexView getIndex() {
				return null;
			}

			@Override
			public PathCollection getRootDirectories() {
				return PathList.of(roots);
			}

			@Override
			public PathCollection getResolvedPaths() {
				return PathList.empty();
			}

			@Override
			public ArtifactKey getKey() {
				return null;
			}

			@Override
			public ResolvedDependency getResolvedDependency() {
				return null;
			}

			@Override
			public <T> T apply(Function<OpenPathTree, T> function) {
				return null;
			}

			@Override
			public void accept(Consumer<OpenPathTree> consumer) {
			}
		};
		return new ApplicationArchivesBuildItem(archive, List.of());
	}
}