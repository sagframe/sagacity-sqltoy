package org.sagacity.sqltoy.quarkus.deployment;

import java.io.File;
import java.net.JarURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import org.sagacity.sqltoy.config.SqlResourceScanner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.quarkus.deployment.ApplicationArchive;
import io.quarkus.deployment.builditem.ApplicationArchivesBuildItem;
import io.quarkus.paths.PathCollection;

/**
 * @project sagacity-sqltoy
 * @description 增强期资源展开:复用 sqltoy core 自身的扫描器(SqlResourceScanner,与运行期完全相同的 Ant
 *              匹配与 classpath*: 语义)把 sql-resources-dir / translate-config
 *              的目录配置展开为具体的 classpath 资源路径,供 native 镜像登记与清单方式加载。扫描结果统一归一为
 *              classpath 相对路径 (jar 内 entry 名、或 File 相对应用 classes 根目录的路径)。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
final class SqlToyResourceExpansion {

	private static final Logger LOGGER = LoggerFactory.getLogger(SqlToyResourceExpansion.class);

	private static final String JAR = "jar";

	private static final String RESOURCE = "resource";

	private static final String CLASSPATH = "classpath";

	/**
	 * 缓存翻译配置文件的识别后缀(与 TranslateConfigParse.isTranslateConfig 一致)
	 */
	private static final String[] TRANSLATE_SUFFIXES = { "-translate.xml", "-translates.xml", ".trans.xml",
			".translate.xml", ".translates.xml" };

	/**
	 * 应用档案的 classes 根目录(target/classes、target/test-classes 等),用于把 File
	 * 形态的扫描结果归一为资源路径
	 */
	private final List<Path> classRoots;

	SqlToyResourceExpansion(ApplicationArchivesBuildItem applicationArchives) {
		List<Path> roots = new ArrayList<>();
		for (ApplicationArchive archive : applicationArchives.getAllArchives()) {
			PathCollection directories = archive.getRootDirectories();
			if (directories != null) {
				for (Path directory : directories) {
					roots.add(directory.toAbsolutePath().normalize());
				}
			}
		}
		this.classRoots = roots;
	}

	/**
	 * 展开 sql-resources-dir / sql-resources 为 .sql.xml 资源清单
	 */
	List<String> expandSqlXmlResources(String resourcesDir, List<String> explicitResources) {
		LinkedHashSet<String> result = new LinkedHashSet<>();
		if ((resourcesDir == null || resourcesDir.isEmpty()) && explicitResources.isEmpty()) {
			return new ArrayList<>(result);
		}
		try {
			for (Object item : SqlResourceScanner.getSqlResources(resourcesDir, explicitResources)) {
				String resourceName = toResourceName(item);
				if (resourceName != null) {
					result.add(resourceName);
				}
			}
		} catch (Exception e) {
			LOGGER.warn(
					"sqltoy: failed to expand sql resources at build time, sql files may be missing in the native image!",
					e);
		}
		return new ArrayList<>(result);
	}

	/**
	 * 展开缓存翻译配置:条目以翻译配置文件名结尾视为单文件,否则视为目录,与 core
	 * TranslateConfigParse.getTranslateFiles 的解析口径一致(jar 内按 entry 前缀匹配、文件目录仅单层)。
	 * 未配置时按 core 默认位置展开(classpath:sqltoy-translate.xml;classpath:translates)
	 */
	List<String> expandTranslateConfigResources(String translateConfig) {
		String spec = (translateConfig == null || translateConfig.isEmpty())
				? "classpath:sqltoy-translate.xml;classpath:translates"
				: translateConfig;
		LinkedHashSet<String> result = new LinkedHashSet<>();
		ClassLoader classLoader = classLoader();
		for (String item : SqlToyBuildTimeSettings.paths(spec)) {
			String realRes = item;
			boolean startClasspath = false;
			if (realRes.toLowerCase(Locale.ROOT).startsWith(CLASSPATH + "*:")) {
				realRes = realRes.substring(11).trim();
				startClasspath = true;
			} else if (realRes.toLowerCase(Locale.ROOT).startsWith(CLASSPATH + ":")) {
				realRes = realRes.substring(10).trim();
				startClasspath = true;
			}
			while (realRes.startsWith("/")) {
				realRes = realRes.substring(1);
			}
			try {
				Enumeration<URL> urls = startClasspath
						? SqlResourceScanner.getClasspathResourceUrls(realRes, classLoader)
						: SqlResourceScanner.getResourceUrls(realRes, classLoader);
				while (urls != null && urls.hasMoreElements()) {
					collectTranslateResources(urls.nextElement(), realRes, result);
				}
			} catch (Exception e) {
				LOGGER.warn("sqltoy: failed to expand translate config [{}] at build time!", item, e);
			}
		}
		return new ArrayList<>(result);
	}

	private void collectTranslateResources(URL url, String realRes, Set<String> result) throws Exception {
		String protocol = url.getProtocol();
		if (JAR.equals(protocol)) {
			JarURLConnection connection = (JarURLConnection) url.openConnection();
			// 普通jar关闭前禁用共享缓存,close安全释放句柄(Windows热部署不锁定jar)
			connection.setUseCaches(false);
			try (JarFile jar = connection.getJarFile()) {
				Enumeration<JarEntry> entries = jar.entries();
				while (entries.hasMoreElements()) {
					JarEntry entry = entries.nextElement();
					String name = entry.getName();
					// 与 core TranslateConfigParse.getTranslateFiles 同口径:前缀不补斜杠,
					// 单文件配置(如 dict-translate.xml)按 entry 名精确命中,目录配置按前缀匹配
					if (!entry.isDirectory() && name.startsWith(realRes) && isTranslateConfig(name)) {
						result.add(name);
					}
				}
			}
		} else if (RESOURCE.equals(protocol)) {
			if (isTranslateConfig(realRes)) {
				result.add(realRes);
			}
		} else {
			File file = new File(url.toURI());
			if (file.isDirectory()) {
				// 与 core TranslateConfigParse 的文件目录口径一致:仅单层目录下的文件,不递归子目录
				try (Stream<Path> paths = Files.list(file.toPath())) {
					for (Path path : (Iterable<Path>) paths::iterator) {
						if (Files.isRegularFile(path) && isTranslateConfig(path.getFileName().toString())) {
							String resourceName = toResourceName(path.toFile());
							if (resourceName != null) {
								result.add(resourceName);
							}
						}
					}
				}
			} else if (isTranslateConfig(file.getName())) {
				String resourceName = toResourceName(file);
				if (resourceName != null) {
					result.add(resourceName);
				}
			}
		}
	}

	/**
	 * 扫描结果归一为 classpath 资源路径:String 原样;jar URL 取 entry 名;File 取相对 classes 根目录的路径
	 */
	String toResourceName(Object item) {
		if (item instanceof String) {
			return (String) item;
		}
		try {
			if (item instanceof URL) {
				URL url = (URL) item;
				String protocol = url.getProtocol();
				if (JAR.equals(protocol)) {
					String path = url.getPath();
					int markIndex = path.lastIndexOf("!/");
					String entry = (markIndex > -1) ? path.substring(markIndex + 2) : path;
					return decodeJarEntryName(entry);
				}
				if (RESOURCE.equals(protocol)) {
					return url.getPath();
				}
				return toResourceName(new File(url.toURI()));
			}
			if (item instanceof File) {
				return relativize(((File) item).toPath());
			}
		} catch (Exception e) {
			LOGGER.debug("sqltoy: skip unrecognized sql resource item: {}", item);
		}
		return null;
	}

	/**
	 * jar entry 名还原为真实 entry 名:core 扫描器(SqlResourceScanner.encodeJarEntryName)按 URI
	 * 路径规则把 空格 / % / # / ? / [ ] 等字符转义成 %xx 后拼进 URL,而 native 资源登记与运行期加载用的都是真实 entry
	 * 名。
	 * <li>单参 URI 构造器把入参当"已转义原文"解析:getPath() 仅解码 %xx(UTF-8),字面 + 原样保留 (URI 路径中 +
	 * 不表示空格)。此前用的多参构造器把入参当"已解码路径",先转义再解码等于不解码, 带转义字符的 sql.xml 被登记成
	 * my%20file.sql.xml 这样的名字,在 native 镜像内静默缺失</li>
	 * <li>原文不是合法 URI(未经转义直接拼入的字面空格、[ ] 等,或畸形 % 序列)时其本身已是明文,
	 * 按原样返回,与此前行为一致,避免原本可用的资源反被丢弃</li>
	 * 
	 * @param entry jar URL 中最后一个 "!/" 之后的部分
	 * @return 真实 entry 名
	 */
	private static String decodeJarEntryName(String entry) {
		try {
			// entry 含冒号被解析成 scheme 时取不到 path,同样按原样返回
			String decoded = new URI(entry).getPath();
			return (decoded == null) ? entry : decoded;
		} catch (URISyntaxException e) {
			return entry;
		}
	}

	private String relativize(Path path) {
		Path normalized = path.toAbsolutePath().normalize();
		for (Path root : classRoots) {
			if (normalized.startsWith(root)) {
				return root.relativize(normalized).toString().replace('\\', '/');
			}
		}
		LOGGER.warn("sqltoy: resource [{}] is not under the application classes directories, "
				+ "it can not be registered for the native image!", normalized);
		return null;
	}

	/**
	 * 与 TranslateConfigParse.isTranslateConfig 一致的文件名判定
	 */
	static boolean isTranslateConfig(String fileName) {
		String lower = fileName.toLowerCase(Locale.ROOT);
		for (String suffix : TRANSLATE_SUFFIXES) {
			if (lower.endsWith(suffix)) {
				return true;
			}
		}
		return false;
	}

	private static ClassLoader classLoader() {
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		return (loader != null) ? loader : SqlToyResourceExpansion.class.getClassLoader();
	}
}
