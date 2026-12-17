package org.sagacity.sqltoy.link;

import java.io.Serializable;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;

import javax.sql.DataSource;

import org.bson.Document;
import org.bson.conversions.Bson;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.NoSqlConfigModel;
import org.sagacity.sqltoy.config.model.NoSqlFieldsModel;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.dialect.QueryExecutorBuilder;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.integration.MongoQuery;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.inner.DataSetResult;
import org.sagacity.sqltoy.model.inner.QueryExecutorExtend;
import org.sagacity.sqltoy.plugins.nosql.MongoElasticOperations;
import org.sagacity.sqltoy.utils.BeanUtil;
import org.sagacity.sqltoy.utils.ResultUtils;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mongodb.client.AggregateIterable;

/**
 * @project sagacity-sqltoy
 * @description 提供基于mongodb的查询服务(利用sqltoy组织查询的语句机制的优势提供查询相关功能,增删改暂时不提供)
 * @author zhongxuchen
 * @version v1.0,Date:2018-01-01
 * @modify Date:2020-05-29 调整mongo的注入方式,剔除之前MongoDbFactory模式,直接使用MongoTemplate
 */
public class Mongo extends BaseLink {

	private static final long serialVersionUID = -4443964509492022973L;

	/**
	 * 定义日志
	 */
	private final Logger logger = LoggerFactory.getLogger(Mongo.class);

	private final String ERROR_MESSAGE = "mongo query requires <mql id=\"\" collection=\"\" fields=\"\"></mql> configuration, please make sure the configuration is correct!";

	/**
	 * 基于spring-data的mongo工厂类
	 */
	private MongoQuery mongoQuery;

	/**
	 * 查询语句
	 */
	private String sql;

	/**
	 * sql中的参数名称
	 */
	private String[] names;

	/**
	 * 参数对应的值
	 */
	private Object[] values;

	/**
	 * 查询条件赋值的对象,自动根据sql中的参数名称跟对象的属性进行匹配提取响应的值作为条件
	 */
	private Serializable params;

	/**
	 * 返回结果类型
	 */
	private Type resultType;

	/**
	 * 返回结果是Map类型，属性标签是否需要驼峰化命名处理
	 */
	private Boolean humpMapLabel;

	/**
	 * @param sqlToyContext sqltoy全局上下文对象
	 * @param dataSource    mongo查询绑定的数据源，null表示使用默认数据源
	 */
	public Mongo(SqlToyContext sqlToyContext, DataSource dataSource) {
		super(sqlToyContext, dataSource);
	}

	public Mongo sql(String sql) {
		this.sql = sql;
		return this;
	}

	public Mongo names(String... names) {
		this.names = names;
		return this;
	}

	public Mongo values(Object... values) {
		this.values = values;
		return this;
	}

	public Mongo entity(Serializable entityVO) {
		this.params = entityVO;
		return this;
	}

	public Mongo resultType(Type resultType) {
		this.resultType = resultType;
		return this;
	}

	public Mongo humpMapLabel(Boolean humpMapLabel) {
		this.humpMapLabel = humpMapLabel;
		return this;
	}

	/**
	 * 获取单条记录
	 * 
	 * @return 查询结果的第一条记录，无记录时返回null，多于一行的查询结果会抛出异常
	 */
	public Object getOne() {
		List<?> result = find();
		if (result == null || result.isEmpty()) {
			return null;
		}
		if (result.size() == 1) {
			return result.get(0);
		}
		throw new IllegalArgumentException("getOne expect a single record but found [" + result.size()
				+ "] rows, please check the query conditions!");
	}

	/**
	 * 集合记录查询
	 * 
	 * @return 查询结果集合，设置了resultType时行为其类型实例，否则为Map结构
	 */
	public List<?> find() {
		QueryExecutor queryExecutor = build();
		SqlToyConfig sqlToyConfig = sqlToyContext.getSqlToyConfig(sql, SqlType.search, "", null);
		NoSqlConfigModel noSqlModel = sqlToyConfig.getNoSqlConfigModel();
		if (noSqlModel == null || noSqlModel.getCollection() == null || noSqlModel.getFields() == null) {
			throw new IllegalArgumentException(ERROR_MESSAGE);
		}
		try {
			QueryExecutorExtend extend = queryExecutor.getInnerModel();
			// update 2022-6-16 补全参数统一构造处理
			QueryExecutorBuilder.initQueryExecutor(sqlToyContext, extend, sqlToyConfig, false);
			// 最后的执行语句
			String realMql = MongoElasticOperations.wrapMql(sqlToyConfig, extend.getParamsName(),
					extend.getParamsValue(sqlToyContext, sqlToyConfig));
			// 聚合查询
			if (noSqlModel.isHasAggs()) {
				return aggregate(sqlToyConfig, realMql, (Class) extend.resultType, extend.humpMapLabel);
			}
			if (sqlToyContext.isDebug()) {
				logger.debug("findByMongo script={}", realMql);
			}
			return findTop(sqlToyConfig, null, realMql, (Class) extend.resultType, extend.humpMapLabel);
		} catch (Exception e) {
			logger.error("find method execution failed", e);
			throw new DataAccessException(e);
		}
	}

	/**
	 * 查询前多少条记录
	 * 
	 * @param topSize 获取最前面的记录数量，值小于等于1时表示按总记录数的比例提取
	 * @return 符合条件的前topSize条记录集合
	 */
	public List<?> findTop(final Float topSize) {
		QueryExecutor queryExecutor = build();
		SqlToyConfig sqlToyConfig = sqlToyContext.getSqlToyConfig(sql, SqlType.search, "", null);
		NoSqlConfigModel noSqlModel = sqlToyConfig.getNoSqlConfigModel();
		if (noSqlModel == null || noSqlModel.getCollection() == null || noSqlModel.getFields() == null) {
			throw new IllegalArgumentException(ERROR_MESSAGE);
		}
		try {
			QueryExecutorExtend extend = queryExecutor.getInnerModel();
			QueryExecutorBuilder.initQueryExecutor(sqlToyContext, extend, sqlToyConfig, false);
			// 最后的执行语句
			String realMql = MongoElasticOperations.wrapMql(sqlToyConfig, extend.getParamsName(),
					extend.getParamsValue(sqlToyContext, sqlToyConfig));
			if (sqlToyContext.isDebug()) {
				logger.debug("findTopByMongo script={}", realMql);
			}
			return findTop(sqlToyConfig, topSize, realMql, (Class) extend.resultType, extend.humpMapLabel);
		} catch (Exception e) {
			logger.error("findTop method execution failed", e);
			throw new DataAccessException(e);
		}
	}

	/**
	 * 分页查询
	 * 
	 * @param page 分页模型对象，提供页号(pageNo)、每页记录数(pageSize)等分页参数
	 * @return 分页查询结果，包含符合条件的记录总数及当页数据
	 */
	public Page findPage(Page page) {
		QueryExecutor queryExecutor = build();
		SqlToyConfig sqlToyConfig = sqlToyContext.getSqlToyConfig(sql, SqlType.search, "", null);
		NoSqlConfigModel noSqlModel = sqlToyConfig.getNoSqlConfigModel();
		if (noSqlModel == null || noSqlModel.getCollection() == null || noSqlModel.getFields() == null) {
			throw new IllegalArgumentException(ERROR_MESSAGE);
		}
		try {
			QueryExecutorExtend extend = queryExecutor.getInnerModel();
			QueryExecutorBuilder.initQueryExecutor(sqlToyContext, extend, sqlToyConfig, false);
			// 最后的执行语句
			String realMql = MongoElasticOperations.wrapMql(sqlToyConfig, extend.getParamsName(),
					extend.getParamsValue(sqlToyContext, sqlToyConfig));
			if (sqlToyContext.isDebug()) {
				logger.debug("findPageByMongo script={}", realMql);
			}
			return findPage(sqlToyConfig, page, realMql, (Class) extend.resultType, extend.humpMapLabel);
		} catch (Exception e) {
			logger.error("findPage method execution failed", e);
			throw new DataAccessException(e);
		}
	}

	/**
	 * 构造统一的查询条件
	 * 
	 * @return 组装了sql、参数和结果类型的QueryExecutor查询执行对象
	 */
	private QueryExecutor build() {
		QueryExecutor queryExecutor = null;
		if (params != null) {
			queryExecutor = new QueryExecutor(sql, params);
		} else {
			queryExecutor = new QueryExecutor(sql).names(names).values(values);
		}
		if (resultType != null) {
			queryExecutor.resultType(resultType);
		}
		queryExecutor.humpMapLabel(humpMapLabel);
		return queryExecutor;
	}

	/**
	 * 分页查询
	 * 
	 * @param sqlToyConfig mongo查询对应的sql配置模型
	 * @param pageModel    分页模型对象，提供页号、每页记录数、超页是否回到第一页等参数
	 * @param mql          最终执行的mongo查询语句
	 * @param resultClass  行记录返回的目标类型，null时返回Map结构
	 * @param humpMapLabel Map结构行的字段标签是否做驼峰化处理
	 * @return 分页查询结果，包含符合条件的记录总数及当页数据
	 * @throws Exception
	 */
	private Page findPage(SqlToyConfig sqlToyConfig, Page pageModel, String mql, Class resultClass,
			Boolean humpMapLabel) throws Exception {
		Page result = new Page();
		result.setPageNo(pageModel.getPageNo());
		result.setPageSize(pageModel.getPageSize());
		// 查询总记录
		result.setRecordCount(getMongoQuery().count(mql, sqlToyConfig.getNoSqlConfigModel().getCollection()));
		boolean isOverPageToFirst = false;
		// 使用全局默认值
		if (sqlToyContext.getOverPageToFirst() != null) {
			isOverPageToFirst = sqlToyContext.getOverPageToFirst();
		}
		// 以pageModel中指定的为准
		if (pageModel.getOverPageToFirst() != null) {
			isOverPageToFirst = pageModel.getOverPageToFirst();
		}
		if (result.getRecordCount() == 0) {
			if (isOverPageToFirst) {
				result.setPageNo(1L);
			}
			return result;
		}
		Long skip;
		Integer limit;
		// 设置分页
		if (result.getPageNo() == -1) {
			skip = 0L;
			limit = Long.valueOf(result.getRecordCount()).intValue();
		} else {
			boolean isOverPage = (pageModel.getPageNo()
					* pageModel.getPageSize() >= (result.getRecordCount() + pageModel.getPageSize()));
			if (isOverPage && !isOverPageToFirst) {
				return result;
			}
			long realStartPage = isOverPage ? 1 : pageModel.getPageNo();
			result.setPageNo(realStartPage);
			skip = (realStartPage - 1) * pageModel.getPageSize();
			limit = pageModel.getPageSize();
		}
		int maxPageSize = sqlToyContext.getPageFetchSizeLimit();
		if (maxPageSize > 0 && limit > maxPageSize) {
			logger.warn(
					"illegal page query, fetched record count:{} exceeds the:{} limit, adjustable via config:spring.sqltoy.pageFetchSizeLimit (-1 means no limit),mql={}",
					limit, maxPageSize, sqlToyConfig.getIdOrSql());
			result.setRecordCount(0L);
			return result;
		}
		List<Document> rs = getMongoQuery().find(mql, Document.class,
				sqlToyConfig.getNoSqlConfigModel().getCollection(), skip, limit);
		if (rs != null && rs.size() > 0) {
			int rowSize = rs.size();
			if (result.getPageNo() == -1) {
				result.setRecordCount(rowSize);
				result.setPageSize(rowSize);
			} else {
				long recordCnt = result.getRecordCount();
				long minCount = (result.getPageNo() - 1) * result.getPageSize() + rowSize;
				// 实际记录量> 总记录数(可能从缓存获取),rowSize<=pageSize 防止关联查询导致单页记录数量扩大
				if (minCount > recordCnt && rowSize <= result.getPageSize()) {
					if (rowSize > 0) {
						result.setRecordCount(minCount);
					}
				} // 第2页，7条不足一页，total>17,说明total过大不正确
				else if (rowSize < result.getPageSize() && recordCnt > minCount && minCount >= 0) {
					result.setRecordCount(minCount);
				}
			}
			result.setRows(extractFieldValues(sqlToyConfig, rs.iterator(), resultClass, humpMapLabel));
		}
		return result;
	}

	/**
	 * 取top记录
	 * 
	 * @param sqlToyConfig mongo查询对应的sql配置模型
	 * @param topSize      限制返回的记录数量，null表示不限制，值小于等于1时按总记录数的比例提取
	 * @param mql          最终执行的mongo查询语句
	 * @param resultClass  行记录返回的目标类型，null时返回Map结构
	 * @param humpMapLabel Map结构行的字段标签是否做驼峰化处理
	 * @return 查询结果记录集合，无记录时返回空集合
	 * @throws Exception
	 */
	private List<?> findTop(SqlToyConfig sqlToyConfig, Float topSize, String mql, Class resultClass,
			Boolean humpMapLabel) throws Exception {
		Integer limit = null;
		if (topSize != null) {
			if (topSize > 1) {
				limit = topSize.intValue();
			} else {
				// 按比例提取
				long count = getMongoQuery().count(mql, sqlToyConfig.getNoSqlConfigModel().getCollection());
				limit = Double.valueOf(count * topSize.floatValue()).intValue();
			}
		}
		List<Document> rs = getMongoQuery().find(mql, Document.class,
				sqlToyConfig.getNoSqlConfigModel().getCollection(), null, limit);
		if (rs == null || rs.isEmpty()) {
			return new ArrayList();
		}
		return extractFieldValues(sqlToyConfig, rs.iterator(), resultClass, humpMapLabel);
	}

	/**
	 * 聚合统计查询
	 * 
	 * @param sqlToyConfig mongo聚合查询对应的sql配置模型
	 * @param mql          mongo聚合管道查询语句
	 * @param resultClass  行记录返回的目标类型，null时返回Map结构
	 * @param humpMapLabel Map结构行的字段标签是否做驼峰化处理
	 * @return 聚合统计结果集合
	 * @throws Exception
	 */
	private List<?> aggregate(SqlToyConfig sqlToyConfig, String mql, Class resultClass, Boolean humpMapLabel)
			throws Exception {
		String realMql = mql.trim();
		if (realMql.startsWith("{") && realMql.endsWith("}")) {
			realMql = realMql.substring(1, realMql.length() - 1).trim();
		}
		if (realMql.startsWith("[") && realMql.endsWith("]")) {
			realMql = realMql.substring(1, realMql.length() - 1);
		}
		if (sqlToyContext.isDebug()) {
			logger.debug("aggregateByMongo script={}", realMql);
		}
		String[] aggregates = StringUtil.splitExcludeSymMark(realMql, ",", SqlToyConstants.filters);
		List<Bson> dbObjects = new ArrayList<Bson>();
		for (String json : aggregates) {
			if (StringUtil.isNotBlank(json)) {
				dbObjects.add(Document.parse(json));
			}
		}
		AggregateIterable<Document> out = getMongoQuery()
				.getCollection(sqlToyConfig.getNoSqlConfigModel().getCollection()).aggregate(dbObjects);
		if (out == null) {
			return new ArrayList();
		}
		return extractFieldValues(sqlToyConfig, out.iterator(), resultClass, humpMapLabel);
	}

	private List extractFieldValues(SqlToyConfig sqlToyConfig, Iterator<Document> iter, Class resultClass,
			Boolean humpMapLabel) throws Exception {
		List resultSet = new ArrayList();
		Document row;
		HashMap<String, String[]> linkMap = new HashMap<String, String[]>();
		NoSqlFieldsModel fieldModel = MongoElasticOperations
				.processFields(sqlToyConfig.getNoSqlConfigModel().getFields(), linkMap);
		// 解决field采用id.name:aliasName 或 id.name 形式
		String[] realFields = fieldModel.getFields();
		String[] translateFields = fieldModel.getAliasLabels();
		String[] keys;
		int size;
		String key;
		Document val;
		List rowData;
		while (iter.hasNext()) {
			row = iter.next();
			rowData = new ArrayList();
			for (String name : realFields) {
				// 存在_id.xxx 模式
				keys = linkMap.get(name);
				if (null == keys) {
					rowData.add(row.get(name));
				} else {
					val = row;
					size = keys.length;
					for (int i = 0; i < size; i++) {
						key = keys[i];
						// 最后一个.xx
						if (i == size - 1) {
							rowData.add(val.get(key));
						} else {
							val = (Document) val.get(key);
						}
					}
				}
			}
			resultSet.add(rowData);
		}
		MongoElasticOperations.processTranslate(sqlToyContext, sqlToyConfig, resultSet, translateFields);
		DataSetResult dataSetResult = new DataSetResult();
		dataSetResult.setRows(resultSet);
		dataSetResult.setLabelNames(translateFields);
		// 查询集合的行列转换,对集合进行汇总、行列转换等
		boolean changedCols = ResultUtils.calculate(sqlToyContext.getDesensitizeProvider(), sqlToyConfig, dataSetResult,
				null, null);
		return ResultUtils.wrapQueryResult(sqlToyContext, resultSet, StringUtil.humpFieldNames(translateFields), null,
				resultClass, changedCols, humpMapLabel, false, null, null);
	}

	/**
	 * @return mongo查询操作对象，尚未初始化时按配置反射创建并完成初始化
	 * @throws Exception
	 */
	private MongoQuery getMongoQuery() throws Exception {
		if (this.mongoQuery == null) {
			// 经多加载器解析(优先TCCL),适配应用类在子加载器的环境
			MongoQuery query = (MongoQuery) BeanUtil.loadClass(sqlToyContext.getMongoQueryClass(), null)
					.getDeclaredConstructor().newInstance();
			query.initialize(sqlToyContext);
			// 初始化成功后再发布:失败时不残留半初始化查询对象,下一次调用可重试
			this.mongoQuery = query;
		}
		return mongoQuery;
	}
}
