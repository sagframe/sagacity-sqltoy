package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * @project sagacity-sqltoy
 * @description updateSaveFetch 验证实体:配置在 quarkus.sqltoy.native-entity-proxies
 *              中,构建期预生成 StockInfo$$SqltoyEntityProxy,运行期回调里 get 取 ResultSet
 *              当前行、set 回写当前行
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Entity(tableName = "sqltoy_stock_info")
public class StockInfo implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id
	@Column(name = "stock_id", length = 255)
	private String stockId;

	@Column(name = "stock_code", length = 255)
	private String stockCode;

	@Column(name = "stock_num")
	private Integer stockNum;

	@Column(name = "status")
	private Integer status;

	public StockInfo() {
	}

	public StockInfo(String stockId, String stockCode, Integer stockNum) {
		this.stockId = stockId;
		this.stockCode = stockCode;
		this.stockNum = stockNum;
		this.status = 1;
	}

	public String getStockId() {
		return stockId;
	}

	public void setStockId(String stockId) {
		this.stockId = stockId;
	}

	public String getStockCode() {
		return stockCode;
	}

	public void setStockCode(String stockCode) {
		this.stockCode = stockCode;
	}

	public Integer getStockNum() {
		return stockNum;
	}

	public void setStockNum(Integer stockNum) {
		this.stockNum = stockNum;
	}

	public Integer getStatus() {
		return status;
	}

	public void setStatus(Integer status) {
		this.status = status;
	}
}
