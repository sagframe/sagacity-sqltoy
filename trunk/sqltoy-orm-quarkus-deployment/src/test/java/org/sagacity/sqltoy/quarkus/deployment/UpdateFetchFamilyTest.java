package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.ResultSet;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.callback.EntityUpdateCallback;
import org.sagacity.sqltoy.callback.UpdateRowHandler;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.quarkus.deployment.entity.StockInfo;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

/**
 * @project sagacity-sqltoy
 * @description updateFetch 家族端到端验证(H2 / -Prealdb PostgreSQL 双模式可跑):
 *              <li>实体形态 updateFetch(entity, EntityUpdateCallback,
 *              uniqueProps):存在行→一次交互完成 锁查、修改并返回更新后实体;不存在行→返回 null 且不 insert(与
 *              updateSaveFetch 的本质差异)</li>
 *              <li>updateSaveFetch 的 insert 分支:不存在行自动插入并返回</li>
 *              <li>sql 形态 updateFetch(QueryExecutor,
 *              UpdateRowHandler):可更新结果集上回调内 updateXxx、 行提交由框架统一完成</li>
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
@QuarkusTest
public class UpdateFetchFamilyTest implements RealDbBackedTest {

	@Inject
	LightDao lightDao;

	@Test
	@Transactional
	public void updateFetchEntityUpdatesRowAndReturnsEntity() {
		lightDao.save(new StockInfo("UF-A", "600001", 100));
		try {
			StockInfo query = new StockInfo();
			query.setStockId("UF-A");
			StockInfo hit = lightDao.updateFetch(query, (EntityUpdateCallback<StockInfo>) (entity, rowIndex) -> {
				// 回调拿到的是数据库当前行,扣减库存
				entity.setStockNum(entity.getStockNum() - 30);
			}, "stockId");
			assertNotNull(hit, "存在行应返回实体");
			assertEquals(Integer.valueOf(70), hit.getStockNum(), "返回实体应为修改后的值");
			assertEquals(Integer.valueOf(70), lightDao.loadByIds(StockInfo.class, "UF-A").get(0).getStockNum(),
					"回调修改应落库");
		} finally {
			lightDao.deleteByIds(StockInfo.class, "UF-A");
		}
	}

	@Test
	@Transactional
	public void updateFetchEntityReturnsNullWithoutInsertOnMiss() {
		StockInfo query = new StockInfo();
		query.setStockId("UF-MISS");
		StockInfo miss = lightDao.updateFetch(query, (EntityUpdateCallback<StockInfo>) (entity, rowIndex) -> {
		}, "stockId");
		assertNull(miss, "不存在行应返回 null");
		Long cnt = lightDao.getValue("select count(1) from sqltoy_stock_info where stock_id = 'UF-MISS'", null,
				Long.class);
		assertEquals(Long.valueOf(0), cnt, "updateFetch 不得 insert(区别于 updateSaveFetch)");
	}

	@Test
	@Transactional
	public void updateSaveFetchInsertsOnMiss() {
		// 契约:记录不存在时走 insert 分支,按实体当前值(含主键策略/默认值处理)插入,
		// 修改回调仅作用于已存在的锁定行;返回值为传入实体本身
		StockInfo query = new StockInfo();
		query.setStockId("USF-NEW");
		query.setStockCode("600002");
		query.setStockNum(10);
		StockInfo inserted = lightDao.updateSaveFetch(query, (EntityUpdateCallback<StockInfo>) (entity, rowIndex) -> {
		}, "stockId");
		assertNotNull(inserted, "updateSaveFetch 不存在行应走 insert 分支并返回实体");
		StockInfo loaded = lightDao.loadByIds(StockInfo.class, "USF-NEW").get(0);
		assertEquals("600002", loaded.getStockCode());
		assertEquals(Integer.valueOf(10), loaded.getStockNum());
		lightDao.deleteByIds(StockInfo.class, "USF-NEW");
	}

	@Test
	public void updateFetchSqlFormCommitsRowUpdate() {
		lightDao.save(new StockInfo("UF-SQL", "600003", 1));
		try {
			QueryExecutor queryExecutor = new QueryExecutor(
					"select stock_id, stock_code, stock_num from sqltoy_stock_info where stock_id = 'UF-SQL'");
			lightDao.updateFetch(queryExecutor, new UpdateRowHandler() {
				@Override
				public void updateRow(ResultSet rs, int index) throws Exception {
					// 回调内只做 updateXxx,行提交由框架统一 rs.updateRow()
					rs.updateInt("stock_num", 666);
				}
			});
			assertEquals(Integer.valueOf(666), lightDao.loadByIds(StockInfo.class, "UF-SQL").get(0).getStockNum(),
					"sql 形态 updateFetch 应提交行更新");
		} finally {
			lightDao.deleteByIds(StockInfo.class, "UF-SQL");
		}
	}
}
