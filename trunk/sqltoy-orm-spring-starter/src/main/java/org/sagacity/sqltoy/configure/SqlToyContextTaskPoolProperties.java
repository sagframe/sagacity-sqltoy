package org.sagacity.sqltoy.configure;

import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;

import org.sagacity.sqltoy.SqlToyConstants;

/**
 * @Description :
 * @Date : 2022/12/8 21:49
 * @Author : limliu
 * @Since : JDK 1.8
 */
public class SqlToyContextTaskPoolProperties {

	/**
	 * name of an existing thread pool to use as the default pool when set
	 */
	private String targetPoolName = "none";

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
	 * waiting. On timeout Spring's ThreadPoolTaskExecutor only warns and leaves
	 * remaining tasks running; the Quarkus/Solon self-built pools deliberately
	 * differ here — they force shutdownNow after timeout/interruption so
	 * non-daemon threads cannot block JVM exit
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
