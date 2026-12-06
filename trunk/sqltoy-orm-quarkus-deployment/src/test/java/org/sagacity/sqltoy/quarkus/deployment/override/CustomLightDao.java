package org.sagacity.sqltoy.quarkus.deployment.override;

import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

/**
 * @project sagacity-sqltoy
 * @description 应用自定义 LightDao:验证 @DefaultBean 退让语义(存在同类型应用 bean 时扩展默认产出自动让位)
 */
@Singleton
public class CustomLightDao extends DefaultLightDaoImpl {

	public static final String MARKER = "custom-light-dao";

	@Inject
	public CustomLightDao(SqlToyContext sqlToyContext) {
		super(sqlToyContext);
	}

	public String marker() {
		return MARKER;
	}
}
