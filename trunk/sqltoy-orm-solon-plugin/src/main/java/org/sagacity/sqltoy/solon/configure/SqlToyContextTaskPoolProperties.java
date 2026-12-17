package org.sagacity.sqltoy.solon.configure;

import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;

import org.sagacity.sqltoy.SqlToyConstants;

/**
 * SqlToyContext 任务线程池配置属性
 *
 * @author noear
 * @since 5.6
 */
public class SqlToyContextTaskPoolProperties {
	/**
	 * 指定线程池名称，该属性指定后则以指定的线程池作为默认线程池;
	 * 未配置/空时按参数构建默认线程池,显式none时不建池、回落core的commonPool(与spring starter语义一致)
	 */
	private String targetPoolName;

	/**
	 * 线程前缀
	 */
	private String threadNamePrefix = "sqltoyThreadPool";

	/**
	 * 线程池维护线程的最少数量,核心线程数
	 */
	private Integer corePoolSize = Runtime.getRuntime().availableProcessors() / 2 + 1;

	/**
	 * 线程池维护线程的最大数量
	 */
	private Integer maxPoolSize = Runtime.getRuntime().availableProcessors() * 3;

	/**
	 * 线程池所使用的缓冲队列
	 */
	private Integer queueCapacity = 200;

	/**
	 * 线程池维护线程所允许的空闲时间
	 */
	private Integer keepAliveSeconds = 60;
	/**
	 * 决定使用ThreadPool的shutdown()还是shutdownNow()方法来关闭，默认true(不中断执行中任务)
	 */
	private Boolean waitForTasksToCompleteOnShutdown = Boolean.TRUE;
	/**
	 * 关闭时等待任务结束的秒数,默认 30;<=0 表示不等待;超时或被中断后强制 shutdownNow。
	 * 与 Spring 侧有意不同:Spring 的 ThreadPoolTaskExecutor 超时仅告警、不中断剩余任务
	 */
	private Integer awaitTerminationSeconds = SqlToyConstants.DEFAULT_AWAIT_TERMINATION_SECONDS;
	/**
	 * 拒绝策略
	 */
	private RejectedExecutionHandler rejectedExecutionHandler = new ThreadPoolExecutor.CallerRunsPolicy();

	public String getTargetPoolName() {
		return targetPoolName;
	}

	public void setTargetPoolName(String targetPoolName) {
		this.targetPoolName = targetPoolName;
	}

	public String getThreadNamePrefix() {
		return threadNamePrefix;
	}

	public void setThreadNamePrefix(String threadNamePrefix) {
		this.threadNamePrefix = threadNamePrefix;
	}

	public Integer getCorePoolSize() {
		return corePoolSize;
	}

	public void setCorePoolSize(Integer corePoolSize) {
		this.corePoolSize = corePoolSize;
	}

	public Integer getMaxPoolSize() {
		return maxPoolSize;
	}

	public void setMaxPoolSize(Integer maxPoolSize) {
		this.maxPoolSize = maxPoolSize;
	}

	public Integer getQueueCapacity() {
		return queueCapacity;
	}

	public void setQueueCapacity(Integer queueCapacity) {
		this.queueCapacity = queueCapacity;
	}

	public Integer getKeepAliveSeconds() {
		return keepAliveSeconds;
	}

	public void setKeepAliveSeconds(Integer keepAliveSeconds) {
		this.keepAliveSeconds = keepAliveSeconds;
	}

	public Boolean getWaitForTasksToCompleteOnShutdown() {
		return waitForTasksToCompleteOnShutdown;
	}

	public void setWaitForTasksToCompleteOnShutdown(Boolean waitForTasksToCompleteOnShutdown) {
		this.waitForTasksToCompleteOnShutdown = waitForTasksToCompleteOnShutdown;
	}

	public Integer getAwaitTerminationSeconds() {
		return awaitTerminationSeconds;
	}

	public void setAwaitTerminationSeconds(Integer awaitTerminationSeconds) {
		this.awaitTerminationSeconds = awaitTerminationSeconds;
	}

	public RejectedExecutionHandler getRejectedExecutionHandler() {
		return rejectedExecutionHandler;
	}

	public void setRejectedExecutionHandler(RejectedExecutionHandler rejectedExecutionHandler) {
		this.rejectedExecutionHandler = rejectedExecutionHandler;
	}
}
