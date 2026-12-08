package org.sagacity.sqltoy.translate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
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

	private static TranslateConfigModel restModel(String path) {
		TranslateConfigModel model = new TranslateConfigModel();
		model.setCache("restDict");
		model.setType("rest");
		model.setUrl(baseUrl + path);
		return model;
	}

	private static void respond(HttpExchange exchange, int status, String body) throws IOException {
		// 读掉请求体,避免客户端连接复用/关闭时的半包
		exchange.getRequestBody().readAllBytes();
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
}
