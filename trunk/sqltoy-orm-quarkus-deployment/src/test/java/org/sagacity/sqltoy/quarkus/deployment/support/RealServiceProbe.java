package org.sagacity.sqltoy.quarkus.deployment.support;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Assumptions;

/**
 * @project sagacity-sqltoy
 * @description 真实服务探针(与 core 的 RealDbProbeSupport 同约定):用例读取
 *              target/&lt;db&gt;-probe.properties (由 docker/probe-properties
 *              模板在构建期复制而来)判定 PostgreSQL / MongoDB / Elasticsearch 是否就绪,
 *              不可达时<b>整类跳过</b>而不是报错,有容器时照常全量执行;加 -Dsqltoy.realdb.strict=true
 *              则改为失败 (避免 CI 里"没起容器也绿了")。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public final class RealServiceProbe {

	/**
	 * 探针配置目录(与 core 的约定一致;target/ 不入库)
	 */
	public static final String PROBE_DIR = "target";

	/**
	 * 严格模式开关:为 true 时服务不可达直接失败而非跳过
	 */
	public static final String STRICT_PROPERTY = "sqltoy.realdb.strict";

	/**
	 * 单个端口的TCP探测超时:足够覆盖本机容器,又不会让"无容器"场景等待过久
	 */
	private static final int TCP_TIMEOUT_MS = 800;

	/**
	 * 从地址中提取 host:port(兼容 jdbc:xxx://h:p/db、http://h:p、mongodb://h:p 与 oracle
	 * thin @//h:p/service)
	 */
	private static final Pattern HOST_PORT_PATTERN = Pattern
			.compile("(?:@//|://)(?:\\[([^\\]]+)\\]|([^/:;?]+)):(\\d+)");

	private RealServiceProbe() {
	}

	/**
	 * @param dbPrefix 探针前缀(如 pg / mongo / elastic)
	 * @return 探针配置;文件不存在或读取失败返回 null
	 */
	public static Properties load(String dbPrefix) {
		File cfg = new File(PROBE_DIR + File.separator + dbPrefix + "-probe.properties");
		if (!cfg.exists()) {
			return null;
		}
		Properties properties = new Properties();
		try (InputStream in = new FileInputStream(cfg)) {
			properties.load(in);
		} catch (Exception e) {
			return null;
		}
		return properties;
	}

	/**
	 * 探针配置项(文件缺失或未配置时取默认值),两端空白已去除
	 */
	public static String value(String dbPrefix, String key, String defaultValue) {
		Properties probe = load(dbPrefix);
		String value = (probe == null) ? null : probe.getProperty(key);
		return (value == null || value.isBlank()) ? defaultValue : value.trim();
	}

	/**
	 * @param url jdbc / http / mongodb 等带 host:port 的地址
	 * @return 目标 host:port 是否可建立TCP连接
	 */
	public static boolean isReachable(String url) {
		if (url == null) {
			return false;
		}
		Matcher matcher = HOST_PORT_PATTERN.matcher(url);
		if (!matcher.find()) {
			return false;
		}
		String host = (matcher.group(1) != null) ? matcher.group(1) : matcher.group(2);
		int port = Integer.parseInt(matcher.group(3));
		try (Socket socket = new Socket()) {
			socket.connect(new InetSocketAddress(host, port), TCP_TIMEOUT_MS);
			return true;
		} catch (Exception e) {
			return false;
		}
	}

	/**
	 * @return 是否严格模式(服务不可达即失败)
	 */
	public static boolean strict() {
		return Boolean.parseBoolean(System.getProperty(STRICT_PROPERTY, "false"));
	}

	/**
	 * 服务不可达即中止当前测试类(整类跳过);严格模式下抛出 AssertionError
	 *
	 * @param dbPrefix   探针前缀
	 * @param defaultUrl 探针缺失时的默认地址
	 */
	public static void assumeReachable(String dbPrefix, String defaultUrl) {
		String url = value(dbPrefix, "url", defaultUrl);
		if (isReachable(url)) {
			return;
		}
		String message = "real service [" + dbPrefix + "] not reachable: " + url
				+ " (start it via docker/docker-compose.yml)";
		if (strict()) {
			throw new AssertionError(message + ", sqltoy.realdb.strict=true");
		}
		Assumptions.abort(message + ", skipped");
	}
}
