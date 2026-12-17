package org.sagacity.sqltoy.quarkus;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description sqltoy 扩展内"非 CDI 管理"资源的关闭登记:部分扩展点(如分布式 ID 生成器)由 sqltoy core 经
 *              Class.forName 反射实例化,不受容器生命周期管理,其持有的连接等资源在此登记,由
 *              {@link SqlToyLifecycleObserver} 在应用关闭时统一释放。
 *              <p>
 *              closeAll/closeAllAndSeal 先在同一把锁内原子取走当前全部登记项,再在锁外逐项关闭;并发关闭不会重复关闭
 *              同一资源,单项关闭失败(含 LinkageError)只记录日志、不中断其余资源。closeAllAndSeal 额外进入 closed
 *              状态,关闭开始后新登记的资源会立即关闭,避免应用关闭窗口内晚登记资源泄漏;open 供新应用生命周期开始时
 *              清理上一批残留并重新开放登记。登记表的 JVM 静态作用域与 ClassLoader 一致,不支持同 ClassLoader 下
 *              多应用重叠运行(Quarkus 正常单应用;测试/热部署按 open → closeAllAndSeal 顺序复用)。
 *              </p>
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public final class SqlToyResourceRegistry {

	private static final Logger logger = LoggerFactory.getLogger(SqlToyResourceRegistry.class);

	/**
	 * 登记表与关闭/开启状态共用此锁;关闭动作本身在锁外执行,避免慢关闭阻塞后续登记
	 */
	private static final Object LOCK = new Object();

	private static List<AutoCloseable> RESOURCES = new ArrayList<>();

	/**
	 * true 表示当前应用生命周期已经关闭:之后 register 的资源立即关闭
	 */
	private static volatile boolean closed = false;

	private SqlToyResourceRegistry() {
	}

	/**
	 * 登记一个待关闭资源;已关闭状态下立即关闭该资源,避免晚登记泄漏
	 */
	public static void register(AutoCloseable closeable) {
		if (closeable == null) {
			return;
		}
		synchronized (LOCK) {
			if (!closed) {
				RESOURCES.add(closeable);
				return;
			}
		}
		// 在锁外关闭,避免慢 close 阻塞其它登记/关闭
		closeOne(closeable);
	}

	/**
	 * 原子取走并关闭全部已登记资源;不改变 closed 状态,仅供测试/显式关闭使用
	 */
	public static void closeAll() {
		drainAndClose(false);
	}

	/**
	 * 应用关闭:原子取走并关闭全部登记资源,并进入 closed 状态;之后 register 的资源立即关闭
	 */
	static void closeAllAndSeal() {
		drainAndClose(true);
	}

	/**
	 * 新应用生命周期开始:清理上一轮残留资源并重新开放登记
	 */
	static void open() {
		List<AutoCloseable> leftovers;
		synchronized (LOCK) {
			leftovers = RESOURCES;
			RESOURCES = new ArrayList<>();
			closed = false;
		}
		closeSnapshot(leftovers);
	}

	private static void drainAndClose(boolean seal) {
		List<AutoCloseable> snapshot;
		synchronized (LOCK) {
			if (seal) {
				closed = true;
			}
			if (RESOURCES.isEmpty()) {
				return;
			}
			// 先换出整批再关闭:并发关闭只有一个线程拿到这批资源,不会重复 close
			snapshot = RESOURCES;
			RESOURCES = new ArrayList<>();
		}
		closeSnapshot(snapshot);
	}

	private static void closeSnapshot(List<AutoCloseable> snapshot) {
		for (AutoCloseable resource : snapshot) {
			if (resource != null) {
				closeOne(resource);
			}
		}
	}

	private static void closeOne(AutoCloseable resource) {
		try {
			resource.close();
		} catch (Exception | LinkageError e) {
			// 单项兜底:打完整堆栈后继续关闭其余资源,避免一个坏资源阻断整批释放
			logger.warn("close sqltoy resource failed: {}", resource.getClass().getName(), e);
		}
	}
}
