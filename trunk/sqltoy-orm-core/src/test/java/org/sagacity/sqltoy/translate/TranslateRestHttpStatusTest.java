package org.sagacity.sqltoy.translate;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.HashMap;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.translate.model.CheckerConfigModel;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * REST 翻译缓存 HTTP 状态回归:500/503 空 body 不能当成“成功但无数据”绕过 fail-fast;
 * 200 空 body 仍属成功空结果。
 */
public class TranslateRestHttpStatusTest {

	private static HttpServer server;

	private static String baseUrl;

	@BeforeAll
	public static void startServer() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/empty500", exchange -> respond(exchange, 500, null));
		server.createContext("/empty503", exchange -> respond(exchange, 503, null));
		server.createContext("/empty200", exchange -> respond(exchange, 200, null));
		server.createContext("/ok", exchange -> respond(exchange, 200, "[ [\"k1\",\"v1\"] ]"));
		server.createContext("/gateway", exchange -> respond(exchange, 200, "<html>temporarily unavailable</html>"));
		server.createContext("/changes", exchange -> respond(exchange, 200, "[ [\"restDict\"] ]"));
		server.start();
		baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
	}

	@AfterAll
	public static void stopServer() {
		if (server != null) {
			server.stop(0);
		}
	}

	@Test
	public void http500WithEmptyBodyStillFailsFast() {
		SqlToyContext context = new SqlToyContext();
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> TranslateFactory.getCacheData(context, restModel("/empty500"), null));
		assertTrue(ex.getMessage().contains("failed to fetch translate cache"));
		assertTrue(causeChainContains(ex, "status code:500"), "cause 链应保留 HTTP 状态");
	}

	@Test
	public void http503WithEmptyBodyStillFailsFast() {
		SqlToyContext context = new SqlToyContext();
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> TranslateFactory.getCacheData(context, restModel("/empty503"), null));
		assertTrue(causeChainContains(ex, "status code:503"));
	}

	@Test
	public void http500UnderWarnPolicyReturnsNull() {
		SqlToyContext context = new SqlToyContext();
		context.setTranslateFetchFailPolicy(SqlToyContext.TRANSLATE_FETCH_FAIL_POLICY_WARN);
		assertDoesNotThrow(() -> {
			HashMap<String, Object[]> cache = TranslateFactory.getCacheData(context, restModel("/empty500"), null);
			assertNull(cache);
		});
	}

	@Test
	public void http200WithEmptyBodyIsStillSuccessfulEmpty() {
		SqlToyContext context = new SqlToyContext();
		assertDoesNotThrow(() -> assertNull(
				TranslateFactory.getCacheData(context, restModel("/empty200"), null)),
				"200 空 body 是成功但无数据,不应被 fail-fast 当成拉取失败");
	}

	@Test
	public void http200WithDataStillParses() {
		SqlToyContext context = new SqlToyContext();
		HashMap<String, Object[]> cache = TranslateFactory.getCacheData(context, restModel("/ok"), null);
		assertNotNull(cache);
		assertTrue(cache.containsKey("k1"));
	}

	@Test
	public void malformedSuccessfulResponseIsAChangeCheckFailure() {
		CheckerConfigModel checker = new CheckerConfigModel();
		checker.setType("rest");
		checker.setUrl(baseUrl + "/gateway");
		SqlToyContext context = new SqlToyContext();
		assertThrows(IllegalArgumentException.class,
				() -> TranslateFactory.doCheckWithFailure(context, checker, new Timestamp(0)));
		assertNull(TranslateFactory.doCheck(context, checker, new Timestamp(0)));
	}

	@Test
	public void successfulEmptyAndArrayChangeChecksRetainTheirContracts() throws Exception {
		CheckerConfigModel checker = new CheckerConfigModel();
		checker.setType("rest");
		checker.setIncrement(false);
		SqlToyContext context = new SqlToyContext();
		checker.setUrl(baseUrl + "/empty200");
		assertNull(TranslateFactory.doCheckWithFailure(context, checker, new Timestamp(0)));
		checker.setUrl(baseUrl + "/changes");
		assertTrue(TranslateFactory.doCheckWithFailure(context, checker, new Timestamp(0)).stream()
				.anyMatch(change -> "restDict".equals(change.getCacheName())));
	}

	@Test
	public void malformedResponseRetriesTheSameWindowUntilCacheWriteSucceeds() throws Exception {
		List<String> requests = new CopyOnWriteArrayList<>();
		AtomicInteger attempts = new AtomicInteger();
		server.createContext("/recovering", exchange -> {
			requests.add(new String(readAll(exchange.getRequestBody()), StandardCharsets.UTF_8));
			String body = attempts.incrementAndGet() == 1 ? "<html>gateway failure</html>"
					: "[{\"cacheName\":\"restDict\",\"item\":[\"k\",\"new\"]}]";
			respond(exchange, 200, body);
		});
		CheckerConfigModel checker = new CheckerConfigModel();
		checker.setType("rest");
		checker.setCache("restDict");
		checker.setUrl(baseUrl + "/recovering");
		checker.setCheckFrequency("1");
		TranslateConfigModel model = new TranslateConfigModel();
		model.setCache("restDict");
		IgnoreKeyCaseMap<String, TranslateConfigModel> models = new IgnoreKeyCaseMap<>();
		models.put("restDict", model);
		CacheUpdateFailureRecoveryTest.MemoryManager manager = new CacheUpdateFailureRecoveryTest.MemoryManager();
		CacheUpdateWatcher watcher = new CacheUpdateWatcher(new SqlToyContext(), manager, models,
				new CopyOnWriteArrayList<>(Arrays.asList(checker)), 0, -1);
		java.lang.reflect.Field cursorField = CacheUpdateWatcher.class.getDeclaredField("lastCheckTime");
		cursorField.setAccessible(true);
		@SuppressWarnings("unchecked")
		Map<String, Long> cursors = (Map<String, Long>) cursorField.get(watcher);
		cursors.put(checker.getId(), System.currentTimeMillis() - 10_000);
		try {
			watcher.start();
			assertTrue(manager.updated.await(7, TimeUnit.SECONDS));
		} finally {
			watcher.interrupt();
			watcher.join(2000);
			server.removeContext("/recovering");
		}
		assertFalse(watcher.isAlive());
		assertEquals(requests.get(0), requests.get(1));
		assertEquals("new", manager.data.get("k")[1]);
	}

	private static TranslateConfigModel restModel(String path) {
		TranslateConfigModel model = new TranslateConfigModel();
		model.setCache("restDict");
		model.setType("rest");
		model.setUrl(baseUrl + path);
		return model;
	}

	private static void respond(HttpExchange exchange, int status, String body) throws IOException {
		// 读掉请求体,避免客户端连接复用/关闭时的半包
		readAll(exchange.getRequestBody());
		if (body == null) {
			exchange.sendResponseHeaders(status, -1);
		} else {
			byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
			exchange.sendResponseHeaders(status, bytes.length);
			exchange.getResponseBody().write(bytes);
		}
		exchange.close();
	}

	private static boolean causeChainContains(Throwable ex, String fragment) {
		Throwable cur = ex;
		while (cur != null) {
			if (cur.getMessage() != null && cur.getMessage().contains(fragment)) {
				return true;
			}
			cur = cur.getCause();
		}
		return false;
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
