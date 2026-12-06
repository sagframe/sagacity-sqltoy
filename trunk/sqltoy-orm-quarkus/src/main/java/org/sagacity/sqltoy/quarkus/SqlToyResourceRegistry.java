package org.sagacity.sqltoy.quarkus;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description sqltoy 扩展内"非 CDI 管理"资源的关闭登记:部分扩展点(如分布式 ID 生成器)由 sqltoy core 经
 *              Class.forName 反射实例化,不受容器生命周期管理,其持有的连接等资源在此登记,由
 *              {@link SqlToyShutdownObserver} 在应用关闭时统一释放。close 幂等,登记项在关闭后移除。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public final class SqlToyResourceRegistry {

	private static final Logger logger = LoggerFactory.getLogger(SqlToyResourceRegistry.class);

	private static final List<AutoCloseable> RESOURCES = new CopyOnWriteArrayList<>();

	private SqlToyResourceRegistry() {
	}

	/**
	 * 登记一个待关闭资源
	 */
	public static void register(AutoCloseable closeable) {
		if (closeable != null) {
			RESOURCES.add(closeable);
		}
	}

	/**
	 * 关闭并移除全部已登记资源;单项关闭失败不中断其余资源
	 */
	public static void closeAll() {
		for (AutoCloseable resource : RESOURCES) {
			RESOURCES.remove(resource);
			try {
				resource.close();
			} catch (Exception e) {
				logger.warn("close sqltoy resource failed: {}", e.getMessage());
			}
		}
	}
}
