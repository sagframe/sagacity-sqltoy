package org.sagacity.sqltoy.quarkus;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.quarkus.agroal.runtime.AgroalDataSourceUtil;
import io.quarkus.arc.Arc;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * @project sagacity-sqltoy
 * @description 数据源解析:默认数据源经 CDI(@Default DataSource bean)解析;
 *              命名数据源经 agroal 运行时工具 API({@link AgroalDataSourceUtil},
 *              Quarkus 不为命名数据源注册独立 CDI bean)。供 SqlToyContext 默认数据源
 *              与按名解析(getBean(数据源名))使用。
 *              <p>
 *              不使用已标记 forRemoval 的 io.quarkus.agroal.runtime.DataSources,改用其替代 API AgroalDataSourceUtil。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@ApplicationScoped
public class QuarkusDataSourceResolver {

	private static final Logger logger = LoggerFactory.getLogger(QuarkusDataSourceResolver.class);

	private static final String DEFAULT_DATASOURCE = "default";

	/**
	 * agroal 内部对默认数据源的命名(与 CDI 解析出的默认数据源是同一个,跳过避免重复登记)
	 */
	private static final String AGROAL_DEFAULT_DATASOURCE = "<default>";

	private volatile Map<String, DataSource> dataSources = new ConcurrentHashMap<>();

	@PostConstruct
	public void initialize() {
		Map<String, DataSource> result = new LinkedHashMap<>();
		// 默认数据源:CDI @Default bean(与注入点口径一致);应用自定义额外 DataSource bean 导致歧义时
		// 不阻断启动,退化为仅按 agroal 命名数据源解析
		if (Arc.container() != null) {
			try {
				DataSource cdiDefault = Arc.container().instance(DataSource.class).get();
				if (cdiDefault != null) {
					result.put(DEFAULT_DATASOURCE, cdiDefault);
				}
			} catch (Exception e) {
				logger.warn("resolve default datasource from CDI failed: {}", e.getMessage());
			}
		}
		// 命名数据源:运行时 API 逐个获取(active names 含默认数据源,跳过避免覆盖)
		try {
			for (String name : AgroalDataSourceUtil.activeDataSourceNames()) {
				if (name == null || name.isBlank() || DEFAULT_DATASOURCE.equals(name)
						|| AGROAL_DEFAULT_DATASOURCE.equals(name)) {
					continue;
				}
				DataSource named = AgroalDataSourceUtil.dataSourceIfActive(name).orElse(null);
				if (named != null) {
					result.putIfAbsent(name, named);
				}
			}
		} catch (Exception e) {
			logger.debug("enumerate named datasources failed: {}", e.getMessage());
		}
		this.dataSources = new ConcurrentHashMap<>(result);
	}

	/**
	 * @return 默认数据源;未配置任何数据源时返回 null;仅存在唯一命名数据源时退化为该数据源,
	 *         存在多个命名数据源且未指定默认时返回 null(由调用方明确报错,不静默落到任意库)
	 */
	public DataSource getDefault() {
		return pickDefault(dataSources);
	}

	static DataSource pickDefault(Map<String, DataSource> dataSources) {
		DataSource defaultDataSource = dataSources.get(DEFAULT_DATASOURCE);
		if (defaultDataSource != null) {
			return defaultDataSource;
		}
		// 多个命名数据源且无默认:不猜测,交由上层报错(避免SQL静默落到错误的库)
		return dataSources.size() == 1 ? dataSources.values().iterator().next() : null;
	}

	/**
	 * 按名称解析数据源,名称为空或 "default" 时返回默认数据源
	 */
	public DataSource getByName(String name) {
		if (name == null || name.trim().isEmpty() || DEFAULT_DATASOURCE.equalsIgnoreCase(name.trim())) {
			return getDefault();
		}
		String key = name.trim();
		DataSource dataSource = dataSources.get(key);
		if (dataSource == null) {
			// 懒补:active names 在本类初始化后才可能变化的场景(如运行期新增)
			try {
				dataSource = AgroalDataSourceUtil.dataSourceIfActive(key).orElse(null);
				if (dataSource != null) {
					dataSources.put(key, dataSource);
				}
			} catch (Exception e) {
				logger.debug("resolve named datasource[{}] failed: {}", name, e.getMessage());
			}
		}
		return dataSource;
	}
}
