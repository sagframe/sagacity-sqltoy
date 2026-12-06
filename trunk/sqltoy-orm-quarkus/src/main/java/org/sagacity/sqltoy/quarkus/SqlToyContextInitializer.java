package org.sagacity.sqltoy.quarkus;

import org.sagacity.sqltoy.SqlToyContext;

import io.quarkus.runtime.Startup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description 启动期触发器:@Startup 使 SqlToyContext 在应用启动时即刻创建(initialize 在
 *              SqlToyContextProducer 的生产方法内完成,加载实体元数据、sql.xml、翻译缓存等),
 *              初始化失败即应用启动失败(fail-fast)。JVM 与 native 行为一致:native 下在运行期
 *              初始化阶段执行,数据库访问不会进入镜像构建期。初始化与 bean 创建绑定后,
 *              DAO 及任何注入点经 CDI 依赖链天然保序,无需依赖 @Startup bean 之间的初始化顺序。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@ApplicationScoped
@Startup
public class SqlToyContextInitializer {

	@Inject
	SqlToyContext sqlToyContext;
}
