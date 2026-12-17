package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * FileUtil 兜底分支(getResourceAsStream 取不到、改用 getResources 命中的 URL 开流)的正确性:
 * URL.getFile() 是百分号编码且可能带 query 的 URL 路径,不是文件系统路径,直接喂 FileInputStream
 * 对含空格/中文/[]/# 的名必然失败,jar 与嵌套 jar 的 URL 更不是文件路径。
 * 该兜底服务 RSA 密钥、elastic keystore、properties、翻译配置存在性判定与 XMLUtil 读取
 */
public class FileUtilResourceStreamTest {

	private static final String[] NAMES = { "a b.sql.xml", "中文.sql.xml", "x[y].sql.xml", "h#ash.sql.xml",
			"a+b.sql.xml", "lit%20space.sql.xml", "brace{a}.sql.xml" };

	@TempDir
	Path tempDir;

	/** 只让 getResources 命中、getResourceAsStream 恒 null,强制走兜底分支 */
	private static ClassLoader fallbackOnly(URLClassLoader real) {
		return new ClassLoader(real) {
			@Override
			public InputStream getResourceAsStream(String name) {
				return null;
			}

			@Override
			public Enumeration<URL> getResources(String name) throws java.io.IOException {
				return real.getResources(name);
			}
		};
	}

	private static String readViaFileUtil(ClassLoader cl, String resource) throws Exception {
		ClassLoader old = Thread.currentThread().getContextClassLoader();
		Thread.currentThread().setContextClassLoader(cl);
		try {
			InputStream in = FileUtil.getFileInputStream("classpath:" + resource);
			if (in == null) {
				return null;
			}
			try (InputStream stream = in) {
				return new String(readAll(stream), StandardCharsets.UTF_8);
			}
		} finally {
			Thread.currentThread().setContextClassLoader(old);
		}
	}

	@Test
	public void fallbackOpensTrickyNamedFilesInDirectory() throws Exception {
		Path root = tempDir.resolve("中文 根目录");
		Path dir = root.resolve("res");
		Files.createDirectories(dir);
		for (String name : NAMES) {
			Files.write(dir.resolve(name), ("content:" + name).getBytes(StandardCharsets.UTF_8));
		}
		try (URLClassLoader real = new URLClassLoader(new URL[] { root.toUri().toURL() },
				FileUtilResourceStreamTest.class.getClassLoader())) {
			ClassLoader cl = fallbackOnly(real);
			List<String> missed = new ArrayList<>();
			for (String name : NAMES) {
				String content = readViaFileUtil(cl, "res/" + name);
				if (!("content:" + name).equals(content)) {
					missed.add(name);
				}
			}
			assertEquals(Arrays.asList(), missed, "兜底分支须能读到这些文件");
		}
	}

	@Test
	public void fallbackOpensTrickyNamedEntriesInJar() throws Exception {
		Path jar = tempDir.resolve("中文 目录").resolve("res.jar");
		Files.createDirectories(jar.getParent());
		try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jar))) {
			jos.putNextEntry(new JarEntry("res/"));
			jos.closeEntry();
			for (String name : NAMES) {
				jos.putNextEntry(new JarEntry("res/" + name));
				jos.write(("content:" + name).getBytes(StandardCharsets.UTF_8));
				jos.closeEntry();
			}
		}
		try (URLClassLoader real = new URLClassLoader(new URL[] { jar.toUri().toURL() },
				FileUtilResourceStreamTest.class.getClassLoader())) {
			ClassLoader cl = fallbackOnly(real);
			List<String> missed = new ArrayList<>();
			for (String name : NAMES) {
				String content = readViaFileUtil(cl, "res/" + name);
				if (!("content:" + name).equals(content)) {
					missed.add(name);
				}
			}
			assertEquals(Arrays.asList(), missed, "jar 内 entry 的 URL 不是文件路径,兜底须按 URL 开流");
		}
	}

	@Test
	public void existFileUsesSameFallback() throws Exception {
		Path root = tempDir.resolve("exist-root");
		Path dir = root.resolve("res");
		Files.createDirectories(dir);
		Files.write(dir.resolve("a b.sql.xml"), "x".getBytes(StandardCharsets.UTF_8));
		try (URLClassLoader real = new URLClassLoader(new URL[] { root.toUri().toURL() },
				FileUtilResourceStreamTest.class.getClassLoader())) {
			ClassLoader cl = fallbackOnly(real);
			ClassLoader old = Thread.currentThread().getContextClassLoader();
			Thread.currentThread().setContextClassLoader(cl);
			try {
				try (InputStream in = FileUtil.getFileInputStream("classpath:res/a b.sql.xml")) {
					assertNotNull(in);
				}
				assertEquals(true, FileUtil.existFile("classpath:res/a b.sql.xml"));
			} finally {
				Thread.currentThread().setContextClassLoader(old);
			}
		}
	}

	// jre8同步适配:InputStream.readAllBytes()(JDK9)改循环读取
	private static byte[] readAll(InputStream in) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
		byte[] buf = new byte[8192];
		int n;
		while ((n = in.read(buf)) != -1) {
			out.write(buf, 0, n);
		}
		return out.toByteArray();
	}
}
