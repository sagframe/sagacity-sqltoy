package org.sagacity.sqltoy.quarkus.deployment.override;

import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.service.impl.SqlToyCRUDServiceImpl;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

/**
 * @project sagacity-sqltoy
 * @description 应用自定义 SqlToyCRUDService:验证 @DefaultBean 退让语义
 */
@Singleton
public class CustomCrudService extends SqlToyCRUDServiceImpl {

	public static final String MARKER = "custom-crud-service";

	@Inject
	public CustomCrudService(LightDao lightDao) {
		super(lightDao);
	}

	public String marker() {
		return MARKER;
	}
}
