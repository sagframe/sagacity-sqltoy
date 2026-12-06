package org.sagacity.sqltoy.quarkus;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * @project sagacity-sqltoy
 * @description QuarkusDataSourceResolver 默认数据源解析单测:默认数据源优先;仅存在唯一命名数据源时退化;
 *              存在多个命名数据源且未指定默认时返回 null(由上层报错,避免SQL静默落到任意库)
 */
@DisplayName("Quarkus默认数据源解析")
public class QuarkusDataSourceResolverTest {

	private static DataSource dataSource() {
		return (DataSource) Proxy.newProxyInstance(QuarkusDataSourceResolverTest.class.getClassLoader(),
				new Class<?>[] { DataSource.class }, (proxy, method, args) -> null);
	}

	@Test
	@DisplayName("配置了默认数据源时始终使用默认数据源")
	public void defaultDataSourceWins() {
		DataSource primary = dataSource();
		Map<String, DataSource> dataSources = new LinkedHashMap<>();
		dataSources.put("default", primary);
		dataSources.put("second", dataSource());
		assertSame(primary, QuarkusDataSourceResolver.pickDefault(dataSources));
	}

	@Test
	@DisplayName("无默认数据源且仅有一个命名数据源时退化为该数据源")
	public void singleNamedDataSourceIsUsedAsFallback() {
		DataSource only = dataSource();
		Map<String, DataSource> dataSources = new LinkedHashMap<>();
		dataSources.put("only", only);
		assertSame(only, QuarkusDataSourceResolver.pickDefault(dataSources));
	}

	@Test
	@DisplayName("无默认数据源且有多个命名数据源时返回null,不静默选第一个")
	public void multipleNamedDataSourcesReturnNull() {
		Map<String, DataSource> dataSources = new LinkedHashMap<>();
		dataSources.put("first", dataSource());
		dataSources.put("second", dataSource());
		assertNull(QuarkusDataSourceResolver.pickDefault(dataSources));
	}

	@Test
	@DisplayName("没有任何数据源时返回null")
	public void noDataSourceReturnsNull() {
		assertNull(QuarkusDataSourceResolver.pickDefault(new LinkedHashMap<>()));
	}
}
