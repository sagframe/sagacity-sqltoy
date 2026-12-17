package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.sql.Blob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.lambda.engine.LambdaTypeChecker;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.SqlInjectionLevel;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.FileUtil;
import org.sagacity.sqltoy.utils.SqlUtil;

/** 审计低风险边界的回归用例。 */
public class LowRiskBoundaryFixTest {

	@Test
	public void lambdaTypeCheckIsLocaleIndependent() throws Exception {
		Locale original = Locale.getDefault();
		try {
			Method method = LambdaTypeChecker.class.getDeclaredMethod("compatibleByFieldType", String.class,
					Class.class);
			method.setAccessible(true);
			for (String tag : new String[] { "tr-TR", "az-AZ" }) {
				Locale.setDefault(Locale.forLanguageTag(tag));
				assertFalse((Boolean) method.invoke(null, "java.lang.Integer", String.class),
						tag + " Locale下 Integer 字段仍必须拒绝 String 值");
				assertFalse((Boolean) method.invoke(null, "JAVA.LANG.INTEGER", String.class),
						tag + " Locale下大写类型名也必须归一化后校验");
				assertTrue((Boolean) method.invoke(null, "java.lang.Integer", Integer.class));
				assertTrue((Boolean) method.invoke(null, "java.lang.Number", Integer.class));
				assertTrue((Boolean) method.invoke(null, "java.lang.String", StringBuilder.class));
			}
		} finally {
			Locale.setDefault(original);
		}
	}

	@Test
	public void blobStreamIsClosedAndFreedWhenWriteFails() throws Exception {
		AtomicBoolean closed = new AtomicBoolean(false);
		AtomicBoolean freed = new AtomicBoolean(false);
		AtomicReference<String> boundMethod = new AtomicReference<>();
		Blob blob = blobProxy(new OutputStream() {
			@Override
			public void write(int b) throws IOException {
				throw new IOException("simulated binary write failure");
			}

			@Override
			public void close() {
				closed.set(true);
			}
		}, freed);
		PreparedStatement pst = preparedStatement(boundMethod, false);
		DBProfile profile = mysqlProfile();
		SqlUtil.setParamValue(null, connectionReturning(blob), profile, pst, new byte[] { 1, 2, 3 },
				java.sql.Types.BLOB, 1);
		assertTrue(closed.get(), "write失败后Blob输出流仍必须关闭");
		assertTrue(freed.get(), "绑定失败回退setBytes后应释放Blob");
		assertEquals("setBytes", boundMethod.get(), "绑定失败应回退setBytes");
	}

	@Test
	public void blobStreamCloseFailureStillFreesAndFallsBack() throws Exception {
		AtomicBoolean freed = new AtomicBoolean(false);
		AtomicReference<String> boundMethod = new AtomicReference<>();
		Blob blob = blobProxy(new OutputStream() {
			@Override
			public void write(int b) {
				// ignore
			}

			@Override
			public void close() throws IOException {
				throw new IOException("simulated close failure");
			}
		}, freed);
		PreparedStatement pst = preparedStatement(boundMethod, false);
		SqlUtil.setParamValue(null, connectionReturning(blob), mysqlProfile(), pst, new byte[] { 1, 2, 3 },
				java.sql.Types.BLOB, 1);
		assertTrue(freed.get(), "close失败后也应释放Blob并回退setBytes");
		assertEquals("setBytes", boundMethod.get());
	}

	@Test
	public void blobSuccessPathDoesNotFreeBlob() throws Exception {
		AtomicBoolean closed = new AtomicBoolean(false);
		AtomicBoolean freed = new AtomicBoolean(false);
		AtomicReference<String> boundMethod = new AtomicReference<>();
		Blob blob = blobProxy(new OutputStream() {
			@Override
			public void write(int b) {
				// ignore
			}

			@Override
			public void close() {
				closed.set(true);
			}
		}, freed);
		PreparedStatement pst = preparedStatement(boundMethod, false);
		SqlUtil.setParamValue(null, connectionReturning(blob), mysqlProfile(), pst, new byte[] { 1, 2, 3 },
				java.sql.Types.BLOB, 1);
		assertTrue(closed.get(), "成功路径也必须关闭输出流");
		assertEquals("setBlob", boundMethod.get(), "成功路径应绑定Blob");
		assertFalse(freed.get(), "成功交给驱动后不能提前释放Blob");
	}

	@Test
	public void blobFreedWhenSetBlobThrows() throws Exception {
		AtomicBoolean closed = new AtomicBoolean(false);
		AtomicBoolean freed = new AtomicBoolean(false);
		AtomicReference<String> boundMethod = new AtomicReference<>();
		Blob blob = blobProxy(new OutputStream() {
			@Override
			public void write(int b) {
				// ignore
			}

			@Override
			public void close() {
				closed.set(true);
			}
		}, freed);
		PreparedStatement pst = preparedStatement(boundMethod, true);
		SqlUtil.setParamValue(null, connectionReturning(blob), mysqlProfile(), pst, new byte[] { 1, 2, 3 },
				java.sql.Types.BLOB, 1);
		assertTrue(closed.get());
		assertTrue(freed.get(), "setBlob失败后也应释放Blob");
		assertEquals("setBytes", boundMethod.get(), "setBlob失败应回退setBytes");
	}

	@Test
	public void fileUtilClasspathFallbackDecodesEncodedPath() throws Exception {
		// 空格让URL.toURI()抛URISyntaxException,触发回退分支
		assertEquals("a b c+d.txt", getFileWithRawUrl("/tmp/a b%20c+d.txt").getName(),
				"回退路径应解码%20且保留字面+");
		assertEquals("a+b%20c d.txt", getFileWithRawUrl("/tmp/a%2Bb%2520c d.txt").getName(),
				"%2B应解码为+且%2520只解码一次为%20");
		assertEquals("中文 c d.txt", getFileWithRawUrl("/tmp/%E4%B8%AD%E6%96%87%20c d.txt").getName(),
				"回退路径应按UTF-8解码百分号编码");
	}

	private static File getFileWithRawUrl(String spec) throws Exception {
		ClassLoader original = Thread.currentThread().getContextClassLoader();
		ClassLoader fake = new ClassLoader(null) {
			@Override
			public URL getResource(String name) {
				try {
					return new URL("file", "", 0, spec);
				} catch (Exception e) {
					throw new IllegalStateException(e);
				}
			}
		};
		Thread.currentThread().setContextClassLoader(fake);
		try {
			File file = FileUtil.getFile("classpath:whatever");
			assertNotNull(file, "URL回退路径不应返回null");
			return file;
		} finally {
			Thread.currentThread().setContextClassLoader(original);
		}
	}

	@Test
	public void sqlInjectionBlankValuesAreNotInjection() {
		assertFalse(SqlUtil.isSqlInjection(SqlInjectionLevel.STRICT_WORD, ""));
		assertFalse(SqlUtil.isSqlInjection(SqlInjectionLevel.STRICT_WORD, "   "));
		assertFalse(SqlUtil.isSqlInjection(SqlInjectionLevel.STRICT_WORD, "\t\n"));
		assertFalse(SqlUtil.isSqlInjection(SqlInjectionLevel.STRICT_WORD, (Object) null));
		assertFalse(SqlUtil.isSqlInjection(SqlInjectionLevel.STRICT_WORD, new String[] { "", "   " }));
		assertFalse(SqlUtil.isSqlInjection(SqlInjectionLevel.RELAXED_WORD, " "));
		assertFalse(SqlUtil.isSqlInjection(SqlInjectionLevel.SQL_KEYWORD, ""));
		assertTrue(SqlUtil.isSqlInjection(SqlInjectionLevel.STRICT_WORD, "bad value"));
		assertTrue(SqlUtil.isSqlInjection(SqlInjectionLevel.STRICT_WORD, new String[] { "", "bad value" }));
		assertTrue(SqlUtil.isSqlInjection(SqlInjectionLevel.RELAXED_WORD, "bad>value"));
		assertTrue(SqlUtil.isSqlInjection(SqlInjectionLevel.SQL_KEYWORD, "drop table x"));
	}

	private static DBProfile mysqlProfile() {
		return new DBProfile("jdbc:probe", "mysql", DBType.MYSQL, null, 0, null, null, false);
	}

	private static Connection connectionReturning(Blob blob) {
		return (Connection) Proxy.newProxyInstance(LowRiskBoundaryFixTest.class.getClassLoader(),
				new Class[] { Connection.class }, (proxy, method, args) -> {
					if ("createBlob".equals(method.getName())) {
						return blob;
					}
					Class<?> returnType = method.getReturnType();
					if (returnType == boolean.class) {
						return false;
					}
					if (returnType.isPrimitive() && returnType != void.class) {
						return 0;
					}
					return null;
				});
	}

	private static Blob blobProxy(OutputStream stream, AtomicBoolean freed) {
		return (Blob) Proxy.newProxyInstance(LowRiskBoundaryFixTest.class.getClassLoader(),
				new Class[] { Blob.class }, (proxy, method, args) -> {
					if ("setBinaryStream".equals(method.getName())) {
						return stream;
					}
					if ("free".equals(method.getName())) {
						freed.set(true);
						return null;
					}
					Class<?> returnType = method.getReturnType();
					if (returnType == boolean.class) {
						return false;
					}
					if (returnType.isPrimitive() && returnType != void.class) {
						return 0;
					}
					return null;
				});
	}

	private static PreparedStatement preparedStatement(AtomicReference<String> boundMethod, boolean setBlobThrows) {
		return (PreparedStatement) Proxy.newProxyInstance(LowRiskBoundaryFixTest.class.getClassLoader(),
				new Class[] { PreparedStatement.class }, (proxy, method, args) -> {
					if ("setBlob".equals(method.getName())) {
						if (setBlobThrows) {
							throw new SQLException("simulated setBlob failure");
						}
						boundMethod.set("setBlob");
					} else if ("setBytes".equals(method.getName())) {
						boundMethod.set("setBytes");
					}
					Class<?> returnType = method.getReturnType();
					if (returnType == boolean.class) {
						return false;
					}
					if (returnType.isPrimitive() && returnType != void.class) {
						return 0;
					}
					return null;
				});
	}
}
