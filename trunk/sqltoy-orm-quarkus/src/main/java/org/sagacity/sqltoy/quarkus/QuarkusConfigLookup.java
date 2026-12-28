package org.sagacity.sqltoy.quarkus;

import org.eclipse.microprofile.config.ConfigProvider;
import org.sagacity.sqltoy.integration.AppContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 扩展内"非 CDI 管理"组件(由 sqltoy core 反射实例化的分布式 ID 生成器、Mongo
 *              查询实现等)读取配置的统一入口: 优先取 CDI 托管的配置根/bean,AppContext 不可用或容器内无该
 *              bean(脱离 Quarkus 的单测、 合成 bean 未注册等)时回退到 MicroProfile Config
 *              按键读取;容器查询抛异常按"未找到"处理,不阻断回退。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
final class QuarkusConfigLookup {

	private static final Logger logger = LoggerFactory.getLogger(QuarkusConfigLookup.class);

	private QuarkusConfigLookup() {
	}

	/**
	 * @return 容器内指定类型的 bean;AppContext 为空、无该 bean 或容器查询抛异常时返回 null
	 */
	static <T> T bean(AppContext appContext, Class<T> beanType) {
		if (appContext == null) {
			return null;
		}
		try {
			return appContext.getBean(beanType);
		} catch (Exception e) {
			// 部分容器实现查不到 bean 时抛异常而非返回 null,按"未找到"处理走回退
			logger.debug("resolve {} from AppContext failed: {}", beanType.getName(), e.getMessage());
			return null;
		}
	}

	/**
	 * @return CDI 托管的 sqltoy 配置根;不可用时返回 null(调用方按键回退)
	 */
	static SqlToyRuntimeConfig config(AppContext appContext) {
		return bean(appContext, SqlToyRuntimeConfig.class);
	}

	/**
	 * @return MicroProfile Config 中的字符串值;未配置返回 null
	 */
	static String value(String key) {
		return ConfigProvider.getConfig().getOptionalValue(key, String.class).orElse(null);
	}

	/**
	 * @return MicroProfile Config 中的字符串值;未配置取默认值
	 */
	static String value(String key, String defaultValue) {
		return ConfigProvider.getConfig().getOptionalValue(key, String.class).orElse(defaultValue);
	}

	/**
	 * @return MicroProfile Config 中的长整型值;未配置取默认值
	 */
	static long longValue(String key, long defaultValue) {
		return ConfigProvider.getConfig().getOptionalValue(key, Long.class).orElse(defaultValue);
	}
}
