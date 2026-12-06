package org.sagacity.sqltoy.quarkus.deployment.extension;

import java.util.List;

import org.sagacity.sqltoy.model.OverTimeSql;
import org.sagacity.sqltoy.plugins.OverTimeSqlHandler;

/**
 * @project sagacity-sqltoy
 * @description 按实现类全限定名配置的扩展点(quarkus.sqltoy.over-time-sql-handler=类名):本类不带任何
 *              bean 定义注解,验证扩展在类名形式下经反射实例化并装配到 SqlToyContext
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class NoopOverTimeHandler implements OverTimeSqlHandler {

	private volatile int logged;

	@Override
	public void log(OverTimeSql overTimeSql) {
		logged++;
	}

	@Override
	public List<OverTimeSql> getSlowest(int size, boolean hasSqlId) {
		return List.of();
	}

	public int getLogged() {
		return logged;
	}
}
