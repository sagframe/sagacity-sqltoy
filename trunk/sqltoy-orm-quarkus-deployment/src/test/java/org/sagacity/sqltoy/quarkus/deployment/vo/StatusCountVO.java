package org.sagacity.sqltoy.quarkus.deployment.vo;

import java.io.Serializable;

/**
 * @project sagacity-sqltoy
 * @description 聚合统计结果 VO:status 列经缓存翻译后为字典名称,count 为统计条数
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class StatusCountVO implements Serializable {

	private static final long serialVersionUID = 1L;

	private String status;

	private Long count;

	public StatusCountVO() {
	}

	public StatusCountVO(String status, Long count) {
		this.status = status;
		this.count = count;
	}

	public String getStatus() {
		return status;
	}

	public void setStatus(String status) {
		this.status = status;
	}

	public Long getCount() {
		return count;
	}

	public void setCount(Long count) {
		this.count = count;
	}

	@Override
	public String toString() {
		return "StatusCountVO [status=" + status + ", count=" + count + "]";
	}
}
