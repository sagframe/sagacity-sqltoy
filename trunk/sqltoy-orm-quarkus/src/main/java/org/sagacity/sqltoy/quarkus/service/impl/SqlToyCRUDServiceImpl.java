package org.sagacity.sqltoy.quarkus.service.impl;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.model.CacheMatchFilter;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.ParallelConfig;
import org.sagacity.sqltoy.model.ParallelQuery;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.model.TreeTableModel;
import org.sagacity.sqltoy.service.SqlToyCRUDService;
import org.sagacity.sqltoy.translate.TranslateHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

/**
 * @project sagacity-sqltoy
 * @description 提供一些非常简单业务场景的通用性 Service(纯粹中转 LightDao 操作)。
 *              Quarkus 版为真实 CDI bean(@DefaultBean,应用自定义同类型 bean 时自动退让);
 *              写方法与 spring starter 的 SqlToyCRUDServiceImpl 一致声明 @Transactional(REQUIRED),
 *              读方法为 SUPPORTS:未开启外层事务时不新建事务,处于事务中则加入。
 * @author zhongxuchen
 * @version v1.0,Date:2012-07-16
 */
@SuppressWarnings({ "rawtypes" })
@ApplicationScoped
@DefaultBean
public class SqlToyCRUDServiceImpl implements SqlToyCRUDService {

	protected final Logger logger = LoggerFactory.getLogger(SqlToyCRUDServiceImpl.class);

	protected LightDao lightDao;

	public SqlToyCRUDServiceImpl() {
	}

	@Inject
	public SqlToyCRUDServiceImpl(LightDao lightDao) {
		this.lightDao = lightDao;
	}

	public void setLightDao(LightDao lightDao) {
		this.lightDao = lightDao;
	}

	@Override
	@Transactional
	public Object save(Serializable entity) {
		return lightDao.save(entity);
	}

	@Override
	@Transactional
	public <T extends Serializable> Long saveAll(List<T> entities) {
		return lightDao.saveAll(entities);
	}

	@Override
	@Transactional
	public <T extends Serializable> Long saveAllIgnoreExist(List<T> entities) {
		return lightDao.saveAllIgnoreExist(entities);
	}

	@Override
	@Transactional
	public Long update(Serializable entity, String... forceUpdateProps) {
		if (null == entity) {
			throw new IllegalArgumentException("the entity object for update is null!");
		}
		return lightDao.update(entity, forceUpdateProps);
	}

	@Override
	@Transactional
	public Long updateCascade(Serializable entity, String... forceUpdateProps) {
		if (null == entity) {
			throw new IllegalArgumentException("the entity object for update is null!");
		}
		return lightDao.updateCascade(entity, forceUpdateProps, null, null);
	}

	@Override
	@Transactional
	public Long updateDeeply(Serializable entity) {
		if (null == entity) {
			throw new IllegalArgumentException("the entity object for updateDeeply is null!");
		}
		return lightDao.updateDeeply(entity);
	}

	@Override
	@Transactional
	public <T extends Serializable> Long updateAll(List<T> entities, String... forceUpdateProps) {
		return lightDao.updateAll(entities, forceUpdateProps);
	}

	@Override
	@Transactional
	public <T extends Serializable> Long updateAllDeeply(List<T> entities) {
		return lightDao.updateAllDeeply(entities);
	}

	@Override
	@Transactional
	public Long saveOrUpdate(Serializable entity, String... forceUpdateProps) {
		if (null == entity) {
			throw new IllegalArgumentException("the entity object for saveOrUpdate is null!");
		}
		return lightDao.saveOrUpdate(entity, forceUpdateProps);
	}

	@Override
	@Transactional
	public <T extends Serializable> Long saveOrUpdateAll(List<T> entities, String... forceUpdateProps) {
		return lightDao.saveOrUpdateAll(entities, forceUpdateProps);
	}

	@Override
	@Transactional(TxType.SUPPORTS)
	public <T extends Serializable> T load(T entity) {
		return lightDao.load(entity);
	}

	@Override
	@Transactional(TxType.SUPPORTS)
	public <T extends Serializable> T loadCascade(T entity) {
		return lightDao.loadCascade(entity, null);
	}

	@Override
	@Transactional(TxType.SUPPORTS)
	public <T extends Serializable> List<T> loadAll(List<T> entities) {
		return lightDao.loadAll(entities);
	}

	@Override
	@Transactional(TxType.SUPPORTS)
	public <T extends Serializable> List<T> loadAllCascade(List<T> entities, final Class... cascadeTypes) {
		return lightDao.loadAllCascade(entities, cascadeTypes);
	}

	@Override
	@Transactional(TxType.SUPPORTS)
	public <T extends Serializable> List<T> loadByIds(Class<T> voClass, Object... ids) {
		return lightDao.loadByIds(voClass, ids);
	}

	@Override
	@Transactional
	public Long delete(Serializable entity) {
		return lightDao.delete(entity);
	}

	@Override
	@Transactional
	public <T extends Serializable> Long deleteAll(List<T> entities) {
		return lightDao.deleteAll(entities);
	}

	@Override
	@Transactional
	public Long deleteByIds(Class entityClass, Object... ids) {
		return lightDao.deleteByIds(entityClass, ids);
	}

	@Override
	@Transactional
	public void truncate(final Class entityClass) {
		lightDao.truncate(entityClass);
	}

	@Override
	@Transactional(TxType.SUPPORTS)
	public boolean isUnique(Serializable entity, String... paramsNamed) {
		return lightDao.isUnique(entity, paramsNamed);
	}

	@Override
	@Transactional
	public boolean wrapTreeTableRoute(Serializable entity, String pidField) {
		return lightDao.wrapTreeTableRoute(new TreeTableModel(entity).pidField(pidField));
	}

	@Override
	@Transactional
	public boolean wrapTreeTableRoute(Serializable entity, String pidField, int appendIdSize) {
		return lightDao.wrapTreeTableRoute(new TreeTableModel(entity).pidField(pidField).idLength(appendIdSize));
	}

	@Override
	@Transactional(TxType.SUPPORTS)
	public <T> List<QueryResult<T>> parallelQuery(List<ParallelQuery> parallelQueryList, Map<String, Object> paramsMap,
			ParallelConfig parallelConfig) {
		return lightDao.parallelQuery(parallelQueryList, paramsMap, parallelConfig);
	}

	@Override
	public long generateBizId(String signature, int increment) {
		return lightDao.generateBizId(signature, increment);
	}

	@Override
	public String generateBizId(Serializable entity) {
		return lightDao.generateBizId(entity);
	}

	@Override
	public void translate(Collection dataSet, String cacheName, TranslateHandler handler) {
		lightDao.translate(dataSet, cacheName, null, 1, handler);
	}

	@Override
	public void translate(Collection dataSet, String cacheName, String dictType, Integer index,
			TranslateHandler handler) {
		lightDao.translate(dataSet, cacheName, dictType, index, handler);
	}

	@Override
	public boolean existCache(String cacheName) {
		return lightDao.existCache(cacheName);
	}

	@Override
	public Set<String> getCacheNames() {
		return lightDao.getCacheNames();
	}

	@Override
	public String[] cacheMatchKeys(CacheMatchFilter cacheMatchFilter, String... matchRegexes) {
		return lightDao.cacheMatchKeys(cacheMatchFilter, matchRegexes);
	}

	@Override
	public <T extends Serializable> List<T> convertType(List sourceList, Class<T> resultType) {
		return lightDao.convertType(sourceList, resultType);
	}

	@Override
	public <T extends Serializable> T convertType(Serializable source, Class<T> resultType) {
		return lightDao.convertType(source, resultType);
	}

	@Override
	public <T extends Serializable> Page<T> convertType(Page sourcePage, Class<T> resultType) {
		return lightDao.convertType(sourcePage, resultType);
	}
}