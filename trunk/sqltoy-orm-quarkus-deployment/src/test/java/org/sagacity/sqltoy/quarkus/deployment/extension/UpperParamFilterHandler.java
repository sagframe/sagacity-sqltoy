package org.sagacity.sqltoy.quarkus.deployment.extension;

import org.sagacity.sqltoy.plugins.FilterHandler;

/**
 * @project sagacity-sqltoy
 * @description 测试用自定义参数过滤器:把参数值统一转大写,验证 custom-filter-handler 按类名装配并作用于参数
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class UpperParamFilterHandler implements FilterHandler {

	@Override
	public Object process(Object value, String type) {
		return (value == null) ? null : value.toString().toUpperCase();
	}
}
