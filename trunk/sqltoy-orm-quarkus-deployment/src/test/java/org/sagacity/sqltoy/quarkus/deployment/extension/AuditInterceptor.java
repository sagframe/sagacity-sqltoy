package org.sagacity.sqltoy.quarkus.deployment.extension;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.OperateType;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.plugins.SqlInterceptor;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;

/**
 * @project sagacity-sqltoy
 * @description sql 拦截器 CDI bean:经
 *              quarkus.sqltoy.sql-interceptors=auditInterceptor 按 bean 名称配置,
 *              记录执行过的 sql 以断言拦截链生效,并验证容器注入在拦截器内可用
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Named("auditInterceptor")
@ApplicationScoped
public class AuditInterceptor implements SqlInterceptor {

	/**
	 * 容器注入的上下文(验证按 bean 名称复用的是容器实例而非反射新建对象)
	 */
	@Inject
	SqlToyContext sqlToyContext;

	private final List<String> executedSqls = new CopyOnWriteArrayList<>();

	@Override
	public SqlToyResult decorate(SqlToyContext context, SqlToyConfig sqlToyConfig, OperateType operateType,
			SqlToyResult sqlToyResult, Class entityClass, Integer dbType) {
		if (sqlToyContext == null) {
			throw new IllegalStateException("CDI injection is not available inside the interceptor");
		}
		executedSqls.add(sqlToyResult.getSql());
		return sqlToyResult;
	}

	public boolean hasExecuted(String sqlFragment) {
		return executedSqls.stream().anyMatch(sql -> sql.contains(sqlFragment));
	}

	public int executedCount() {
		return executedSqls.size();
	}
}
