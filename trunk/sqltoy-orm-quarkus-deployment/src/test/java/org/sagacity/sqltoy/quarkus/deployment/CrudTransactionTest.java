package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.quarkus.QuarkusDataSourceResolver;
import org.sagacity.sqltoy.quarkus.deployment.entity.DeptInfo;
import org.sagacity.sqltoy.quarkus.deployment.entity.DictDetail;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfo;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfoDetail;
import org.sagacity.sqltoy.quarkus.deployment.extension.CustomUnifyHandler;
import org.sagacity.sqltoy.quarkus.deployment.support.SeqIdGenerator;
import org.sagacity.sqltoy.quarkus.deployment.support.TestDataSet;
import org.sagacity.sqltoy.quarkus.deployment.vo.StaffInfoVO;
import org.sagacity.sqltoy.service.SqlToyCRUDService;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.transaction.Status;

/**
 * @project sagacity-sqltoy
 * @description @QuarkusTest 真实运行时(Arc+Agroal+Narayana)端到端验证:对象 CRUD(含公共字段统一赋值与
 *              继承字段)、@OneToOne 级联加载、自定义主键生成器、事务提交/整体回滚(实体操作与 xml sql 混用)、
 *              多数据源按名解析与 sql 级 datasource 路由、默认分页大小、并行查询线程池。
 *              默认跑 H2 内存库;mvn test -Prealdb 时整套落到 PostgreSQL(经 {@link RealDbBackedTest})。
 */
@QuarkusTest
public class CrudTransactionTest implements RealDbBackedTest {

	@Inject
	LightDao lightDao;

	@Inject
	SqlToyContext sqlToyContext;

	@Inject
	StaffTxService txService;

	@Inject
	QuarkusDataSourceResolver dataSourceResolver;

	@Inject
	AppContext appContext;

	@Inject
	SqlToyCRUDService crudService;

	@Test
	public void crudRoundTripFillsUnifyAndInheritedFields() {
		StaffInfo staff = new StaffInfo("CRUD-1", "张三", 1);
		lightDao.save(staff);

		List<StaffInfo> loaded = lightDao.loadByIds(StaffInfo.class, "CRUD-1");
		assertEquals(1, loaded.size());
		StaffInfo first = loaded.get(0);
		assertEquals("张三", first.getStaffName());
		// 公共字段经 unify-fields-handler(按 bean 名称配置)自动填充,字段定义在父类 AbstractBaseEntity 上
		assertEquals(CustomUnifyHandler.OPERATOR, first.getCreateBy());
		assertEquals(CustomUnifyHandler.OPERATOR, first.getUpdateBy());
		assertNotNull(first.getCreateTime(), "继承自父类的 createTime 字段应参与 insert");
		assertNotNull(first.getUpdateTime());

		first.setStaffName("李四");
		first.setStatus(2);
		lightDao.update(first);
		StaffInfo updated = lightDao.loadByIds(StaffInfo.class, "CRUD-1").get(0);
		assertEquals("李四", updated.getStaffName());
		assertEquals(2, updated.getStatus());
		assertEquals(CustomUnifyHandler.OPERATOR, updated.getUpdateBy());

		assertEquals(1L, lightDao.deleteByIds(StaffInfo.class, "CRUD-1"));
		assertTrue(lightDao.loadByIds(StaffInfo.class, "CRUD-1").isEmpty());
	}

	@Test
	public void cascadeLoadFillsOneToOneDetail() {
		StaffInfo staff = new StaffInfo("CASC-1", "王五", 1);
		StaffInfoDetail detail = new StaffInfoDetail("CASC-1", "wangwu@sqltoy.org", "杭州");
		lightDao.save(detail);
		lightDao.save(staff);

		StaffInfo loaded = lightDao.load(staff);
		assertNull(loaded.getDetail(), "普通 load 不做级联");

		StaffInfo cascaded = lightDao.loadCascade(staff, null);
		assertNotNull(cascaded.getDetail(), "loadCascade 应填充 @OneToOne 级联属性");
		assertEquals("wangwu@sqltoy.org", cascaded.getDetail().getEmail());

		lightDao.deleteByIds(StaffInfo.class, "CASC-1");
		lightDao.deleteByIds(StaffInfoDetail.class, "CASC-1");
	}

	@Test
	public void customIdGeneratorOnEntityIsUsedOnSave() {
		// 确保字典已就位(避免与其他测试的生成器序号冲突)
		TestDataSet.seedStatusDict(lightDao);
		DictDetail dict = new DictDetail("QUARKUS_TYPE", "K1", "名称1", 1);
		assertNull(dict.getDictId());
		lightDao.save(dict);
		assertNotNull(dict.getDictId(), "主键为空时应由 @Id(generator) 指定的生成器产生");
		assertTrue(dict.getDictId() > 1000, "SeqIdGenerator 从 1000 起递增: " + dict.getDictId());
		assertTrue(SeqIdGenerator.isInitialized(), "生成器实例化后应被 sqltoy 调用 initialize");
		assertEquals(1L, lightDao.deleteByIds(DictDetail.class, dict.getDictId()));
	}

	@Test
	public void transactionCommitPersists() {
		txService.saveInTx("TX-1");
		assertEquals(1, lightDao.loadByIds(StaffInfo.class, "TX-1").size());
		lightDao.deleteByIds(StaffInfo.class, "TX-1");
	}

	@Test
	public void transactionRollbackRevertsBothEntitySaves() {
		assertThrows(IllegalStateException.class, () -> txService.saveTwoThenRollback("TX-2", "TX-3"));
		assertTrue(lightDao.loadByIds(StaffInfo.class, "TX-2").isEmpty(), "事务回滚后第一条记录不应存在");
		assertTrue(lightDao.loadByIds(StaffInfo.class, "TX-3").isEmpty(), "事务回滚后第二条记录不应存在");
	}

	@Test
	public void transactionRollbackRevertsEntitySaveAndSqlXmlUpdateTogether() {
		StaffInfo staff = new StaffInfo("TX-4", "赵六", 1);
		lightDao.save(staff);
		assertThrows(IllegalStateException.class, () -> txService.saveAndUpdateSqlThenRollback("TX-5"));
		// 同一事务内已执行的 xml sql 变更(TX-4 状态改为 9)被一并回滚
		assertEquals(1, lightDao.loadByIds(StaffInfo.class, "TX-4").get(0).getStatus());
		assertTrue(lightDao.loadByIds(StaffInfo.class, "TX-5").isEmpty());
		lightDao.deleteByIds(StaffInfo.class, "TX-4");
	}

	@Test
	public void namedDatasourceResolvesAndSqlLevelDatasourceRoutes() {
		DataSource defaultDataSource = dataSourceResolver.getDefault();
		DataSource second = dataSourceResolver.getByName("second");
		assertNotNull(defaultDataSource, "默认数据源应被解析");
		assertNotNull(second, "命名数据源应被解析");
		assertNotEquals(defaultDataSource, second, "默认与命名数据源应为不同实例");
		assertNull(dataSourceResolver.getByName("not-exists"), "不存在的数据源名应返回 null");
		// sqltoy 框架按名取数据源的口径(AppContext.getBean)
		assertEquals(second, appContext.getBean("second"));
		assertEquals(defaultDataSource, appContext.getBean("default"));
		// sql.xml 中 dataSource="second" 的语句实际路由到命名数据源执行
		// oracle 无 information_schema,按方言取等价计数语句(pg/H2/mssql 走 information_schema.tables)
		String secondTablesSql = "oracle".equalsIgnoreCase(System.getProperty("sqltoy.test.db"))
				? "quarkus_second_tables_oracle"
				: "quarkus_second_tables";
		Long tables = lightDao.getValue(secondTablesSql, null, Long.class);
		assertNotNull(tables);
		assertTrue(tables >= 0, "命名数据源 second 上的查询应可执行, result=" + tables);
	}

	@Test
	public void paginationUsesConfiguredDefaultPageSize() {
		// 该 sql 带 <translate>,首次执行会触发字典缓存整体加载,先确保字典就位
		TestDataSet.seedStatusDict(lightDao);
		lightDao.save(new StaffInfo("PAGE-1", "分页甲", 1));
		lightDao.save(new StaffInfo("PAGE-2", "分页乙", 1));
		lightDao.save(new StaffInfo("PAGE-3", "分页丙", 1));
		// 名称不匹配的记录:证明 recordCount=3 来自 #[...] 过滤而非全表
		lightDao.save(new StaffInfo("PAGE-OTHER", "不匹配记录", 1));
		try {
			Map<String, Object> params = new HashMap<>();
			params.put("staffName", "分页%");
			Page<StaffInfoVO> page = lightDao.findPage(new Page(), "quarkus_find_by_name", params, StaffInfoVO.class);
			// quarkus.sqltoy.default-page-size=2:未显式指定 pageSize 时取配置的默认单页记录数
			assertEquals(3, page.getRecordCount());
			assertEquals(2, page.getRows().size());
			assertEquals(2, page.getPageSize());
			// 第二页取剩余 1 条(Page 构造器参数顺序为 pageSize, pageNo)
			Page<StaffInfoVO> second = lightDao.findPage(new Page<>(2, 2), "quarkus_find_by_name", params,
					StaffInfoVO.class);
			assertEquals(1, second.getRows().size());
			assertEquals("PAGE-3", second.getRows().get(0).getStaffId());
		} finally {
			lightDao.deleteByIds(StaffInfo.class, "PAGE-1", "PAGE-2", "PAGE-3", "PAGE-OTHER");
		}
	}

	@Test
	public void taskExecutorUsesConfiguredPool() throws InterruptedException {
		AtomicReference<String> threadName = new AtomicReference<>();
		AtomicReference<Throwable> failure = new AtomicReference<>();
		CountDownLatch latch = new CountDownLatch(1);
		sqlToyContext.getTaskExecutor().execute(() -> {
			try {
				threadName.set(Thread.currentThread().getName());
			} catch (Throwable e) {
				failure.set(e);
			} finally {
				latch.countDown();
			}
		});
		assertTrue(latch.await(10, TimeUnit.SECONDS), "任务应在 10 秒内执行");
		assertNull(failure.get());
		// quarkus.sqltoy.task-executor.thread-name-prefix=sqltoy-quarkus-test
		assertTrue(threadName.get().startsWith("sqltoy-quarkus-test-"), "线程名应带配置前缀: " + threadName.get());
	}

	@Test
	public void crudServiceWriteMethodsRollBackWholeOperation() {
		// 通用 CRUD Service 写方法与 Spring 版一致声明 @Transactional(REQUIRED):
		// 批量保存中途失败必须整批回滚,不能残留首条数据
		CustomUnifyHandler.resetTransactionStatus();
		StaffInfo first = new StaffInfo("TX-ROLLBACK-1", "回滚甲", 1);
		StaffInfo duplicated = new StaffInfo("TX-ROLLBACK-1", "回滚乙", 1);
		assertThrows(RuntimeException.class, () -> crudService.saveAll(List.of(first, duplicated)),
				"同一批内主键冲突应抛出异常");
		// 插入时 unify-fields-handler 在事务内被回调:证明写方法确实由 @Transactional 拦截
		assertEquals(Integer.valueOf(Status.STATUS_ACTIVE), CustomUnifyHandler.lastTransactionStatus(),
				"CRUD Service 写方法应在活动事务中执行");
		assertTrue(lightDao.loadByIds(StaffInfo.class, "TX-ROLLBACK-1").isEmpty(),
				"批量保存失败应整体回滚,不应残留首条数据");
	}

	@Test
	public void sqlToyEntityMarkedClassWorksAsEntity() {
		DeptInfo dept = new DeptInfo("D-1", "研发部");
		lightDao.save(dept);
		assertEquals("研发部", lightDao.loadByIds(DeptInfo.class, "D-1").get(0).getDeptName());
		lightDao.deleteByIds(DeptInfo.class, "D-1");
	}
}
