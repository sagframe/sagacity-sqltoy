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
	 * name of an existing thread pool to use as the default pool when set;
	 * when unset/empty a default pool is built from these parameters, an
	 * explicit "none" builds no pool and falls back to the JDK commonPool
	 * (same semantics as the spring starter)
	 */
	private String targetPoolName;

	/**
	 * thread name prefix
	 */
	private String threadNamePrefix = "sqltoyThreadPool";

	/**
	 * core number of threads maintained by the pool
	 */
	private Integer corePoolSize = Runtime.getRuntime().availableProcessors() / 2 + 1;

	/**
	 * max number of threads maintained by the pool
	 */
	private Integer maxPoolSize = Runtime.getRuntime().availableProcessors() * 3;

	/**
	 * buffer queue capacity of the pool
	 */
	private Integer queueCapacity = 200;

	/**
	 * idle time allowed for pool threads
	 */
	private Integer keepAliveSeconds = 60;
	/**
	 * whether shutdown() (true, tasks in flight are not interrupted) or
	 * shutdownNow() is used to close the pool, default true
	 */
	private Boolean waitForTasksToCompleteOnShutdown = Boolean.TRUE;
	/**
	 * seconds to await task termination on shutdown, default 30; <=0 means no
	 * waiting; forces shutdownNow after timeout/interruption. Deliberately
	 * different from Spring: Spring's ThreadPoolTaskExecutor only warns on
	 * timeout and leaves remaining tasks running
	 */
	private Integer awaitTerminationSeconds = SqlToyConstants.DEFAULT_AWAIT_TERMINATION_SECONDS;
	/**
	 * rejection policy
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
