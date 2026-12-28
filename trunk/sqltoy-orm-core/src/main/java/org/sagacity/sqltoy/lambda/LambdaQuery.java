package org.sagacity.sqltoy.lambda;

import java.beans.IntrospectionException;
import java.beans.PropertyDescriptor;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import javax.sql.DataSource;

import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.PageOptimize;
import org.sagacity.sqltoy.config.model.SqlWithAnalysis;
import org.sagacity.sqltoy.config.model.Translate;
import org.sagacity.sqltoy.dao.LambdaDao;
import org.sagacity.sqltoy.dialect.utils.SqlServerDialectUtils;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.lambda.engine.AbstractWhere;
import org.sagacity.sqltoy.lambda.engine.SegmentList;
import org.sagacity.sqltoy.lambda.engine.SqlKeyword;
import org.sagacity.sqltoy.lambda.join.ExcludeCols;
import org.sagacity.sqltoy.lambda.join.JoinCol;
import org.sagacity.sqltoy.lambda.join.JoinContext;
import org.sagacity.sqltoy.lambda.join.JoinContext.Operate;
import org.sagacity.sqltoy.lambda.toolkit.FieldNature;
import org.sagacity.sqltoy.link.Query;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.inner.TranslateExtend;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @description lambda查询构建器,单表与多表join统一入口:单表只是join的退化形态,是否join由是否
 *              调用leftJoin/rightJoin/innerJoin自动判定,无需预先选择构建器类型。
 *              无join(单表)走sqltoy实体查询通道(EntityQuery,继承分片/缓存翻译/加密脱敏等内核能力);
 *              有join拼装完整sql走原生sql通道(结果类型可与主表不同,select缺省查询主表全部字段);
 *              注意在单表查询上追加join会切换执行通道,实体级增强不再生效;
 *              编程式缓存翻译(translate/translates)不受通道切换影响:单表自动补充"key as target"查询列
 *              (同列翻译为原地替换,列已在投影中时不重复补列、不在投影中时补"key as column"),
 *              join/SQL通道按结果列别名原地翻译(列值即缓存key);
 *              条件动态化推荐IfPresent语法糖(eqIfPresent/likeIfPresent/inIfPresent等),
 *              复杂动态场景请使用sqltoy的SQL模式(sqlId加#[...]动态段与@if宏,见包说明)
 *              <p>
 *              单表示例: lightDao.lambdaQuery(User.class).eq(User::getStatus, 1)
 *              .like(User::getStaffName,
 *              "张").orderByDesc(User::getCreateTime).find();
 *              </p>
 *              <p>
 *              join示例:
 *              lightDao.lambdaQuery(StaffInfo.class).leftJoin(OrganInfo.class)
 *              .on(StaffInfo::getOrganId,
 *              OrganInfo::getOrganId).eq(StaffInfo::getStatus, 1).find();
 *              </p>
 * @param <T> 查询结果类型:单表即查询实体;join时缺省作为主表与结果类型,主表不同时通过from(entityClass)指定
 * @author zhongxuchen
 */
public final class LambdaQuery<T> extends AbstractWhere<T, LambdaQuery<T>> {

	/**
	 * 绑定的执行dao,为null时终端方法不可用
	 */
	private LambdaDao dao;

	/**
	 * update 2026-11-10 外层组合在<b>渲染期</b>下发的执行库类型:成员经create()构建未bind dao时自身
	 * resolveDbType为-1,方言分支(DB2递归成员隐式JOIN/ClickHouse UNION
	 * DISTINCT/RECURSIVE关键字)会静默失配,
	 * 由外层composeSql下发覆盖本地解析;该值只在一次渲染内有效(composeSql的finally归零),
	 * 避免成员被复用(独立执行/换dataSource/被另一库组合渲染)时长期用旧库类型
	 */
	private Integer propagatedDbType;

	/**
	 * select指定的查询属性名列表(单表通道直接使用,join通道渲染为别名.列 AS 属性)
	 */
	private final List<String> selectFields = new ArrayList<>();

	/**
	 * 编程式缓存翻译定义(单表通道转EntityQuery.translates,join/SQL通道转QueryExecutor.translates);
	 * 保存时即clone,避免调用方复用/修改Translate对象污染查询构建器
	 */
	private final List<Translate> translates = new ArrayList<>();

	/**
	 * distinct去重标记
	 */
	private boolean distinct;

	/**
	 * 是否使用了select别名排序(仅join通道有效)
	 */
	private boolean aliasOrderUsed;

	/**
	 * 单表通道排除字段名(ExcludeCols在单表通道转EntityQuery.unselect)
	 */
	private final List<String> excludeFields = new ArrayList<>();

	/**
	 * 分页优化配置(并行count、count缓存keep-alive等),仅对findPage生效;为null时用全局SqlToyConfig.pageOptimize
	 */
	private PageOptimize pageOptimize;

	/**
	 * 自定义精简count
	 * SQL(仅join/SQL通道的findPage生效,经QueryExecutor.countSql);比@fast内层count更精简的极特殊场景用
	 */
	private String countSql;

	private LambdaQuery(Class<T> entityClass, JoinContext joinContext) {
		super(entityClass, joinContext);
	}

	private static final Logger logger = LoggerFactory.getLogger(LambdaQuery.class);

	private static volatile boolean unboundDbTypeWarned = false;

	public static <T> LambdaQuery<T> create(Class<T> entityClass) {
		if (entityClass == null) {
			throw new DataAccessException("LambdaQuery entityClass must not be null");
		}
		return new LambdaQuery<>(entityClass, new JoinContext(Operate.SELECT, entityClass));
	}

	/**
	 * @description 绑定执行dao,由LightDao的lambdaQuery工厂调用
	 */
	public LambdaQuery<T> bind(LambdaDao dao) {
		this.dao = dao;
		return this;
	}

	/**
	 * @description 兼容旧版按LightDao类型编译的调用方,保持bind(LightDao)二进制签名
	 */
	public LambdaQuery<T> bind(org.sagacity.sqltoy.dao.LightDao dao) {
		return bind((LambdaDao) dao);
	}

	@Override
	protected LambdaQuery<T> instance() {
		// 嵌套条件与当前对象共享参数序号与join上下文
		return new LambdaQuery<>(entityClass, joinContext);
	}

	@Override
	protected ColumnResolver resolverFor(Function<Class<?>, EntityMeta> metaLoader) {
		if (isJoinMode()) {
			// join模式:别名限定列名,字段所属实体须参与join
			return (entity, fieldName) -> joinContext.columnName(entity, fieldName);
		}
		return super.resolverFor(metaLoader);
	}

	@Override
	protected String orderByColumn(ColumnResolver resolver, LambdaFn<?, ?> column) {
		if (!unions.isEmpty()) {
			// union结果只暴露输出列(select别名=属性名),不能再用分支内的表别名限定,否则union根排序非法
			return LambdaUtils.extractProperty(column);
		}
		return super.orderByColumn(resolver, column);
	}

	/**
	 * @return 是否使用了CTE(分支若含WITH,在SQLServer的union派生表包裹中不合法)
	 */
	public boolean hasCte() {
		return !ctes.isEmpty();
	}

	public boolean isComposed() {
		return composed;
	}

	@Override
	public void assemble(Function<Class<?>, EntityMeta> metaLoader) {
		// 组合模式:先装配CTE/@fast内层(各自独立paramSeq),按序续号,保证组合后参数名全局唯一不撞号;
		// 已装配过的内层不把序号回退,避免重复执行/继续追加条件时重新从p1起号
		int seq = 0;
		for (CteDef cte : ctes) {
			cte.query.joinContext.getParamSeq().set(Math.max(cte.query.joinContext.getParamSeq().get(), seq));
			cte.query.assemble(metaLoader);
			seq = cte.query.joinContext.getParamSeq().get();
		}
		if (fastInner != null) {
			fastInner.joinContext.getParamSeq().set(Math.max(fastInner.joinContext.getParamSeq().get(), seq));
			fastInner.assemble(metaLoader);
			seq = fastInner.joinContext.getParamSeq().get();
			// @fast派生表的FROM原始源延迟到composeSqlBody渲染:assemble阶段外层dbType尚未下发,
			// 此处提前getSql()会把未bind内层按-1通用形态冻结进fromRawSource,使DB2递归/CH UNION等
			// 方言分支失配,且后续propagateDbType无法改写已冻结的字符串(见composeSqlBody)
		}
		if (seq > 0) {
			joinContext.getParamSeq().set(Math.max(joinContext.getParamSeq().get(), seq));
		}
		joinContext.markAssembled();
		if (!isJoinMode() && aliasOrderUsed) {
			throw new DataAccessException(
					"Ordering by select alias requires the join channel; single-table queries have no column aliases");
		}
		if (isJoinMode()) {
			// 缺省以结果类型作为主表并做join完整性校验
			if (distinct) {
				joinContext.markDistinct();
			}
			joinContext.assemble(metaLoader);
			// 单表select指定的属性列在join通道注册渲染
			for (String fieldName : selectFields) {
				joinContext.addPlainSelectColumn(fieldName);
			}
		}
		super.assemble(metaLoader);
		// union各分支在外层之后续号装配
		int unionSeq = joinContext.getParamSeq().get();
		for (Object[] u : unions) {
			LambdaQuery<?> unionQuery = (LambdaQuery<?>) u[1];
			unionQuery.joinContext.getParamSeq().set(Math.max(unionQuery.joinContext.getParamSeq().get(), unionSeq));
			unionQuery.assemble(metaLoader);
			unionSeq = unionQuery.joinContext.getParamSeq().get();
		}
		// 分支(含分支自身的union嵌套)占用到的最新序号必须回写外层,否则后续追加的条件会与分支撞号
		joinContext.getParamSeq().set(Math.max(joinContext.getParamSeq().get(), unionSeq));
	}

	/**
	 * @return 是否走join通道:注册了join关联表,或使用了聚合/别名列定义
	 */
	public boolean isJoinMode() {
		return composed || joinContext.isJoinChannel();
	}

	/**
	 * @description 指定join主表,可省略;缺省以结果类型作为主表,结果类型与主表不同时必须指定
	 * @param entityClass 主表实体
	 * @return 自身
	 */
	public LambdaQuery<T> from(Class<?> entityClass) {
		joinContext.registerFrom(entityClass);
		return this;
	}

	/**
	 * CTE定义:name+内层查询+recursive+PG物化hint
	 */
	private static final class CteDef {
		final String name;
		final LambdaQuery<?> query;
		final boolean recursive;
		final Boolean materialized;
		final String[] columns;

		CteDef(String name, LambdaQuery<?> query, boolean recursive, Boolean materialized, String[] columns) {
			this.name = name;
			this.query = query;
			this.recursive = recursive;
			this.materialized = materialized;
			this.columns = columns;
		}
	}

	private final List<CteDef> ctes = new ArrayList<>();

	/**
	 * union组合:[连接符UNION/UNION ALL, 另一查询]
	 */
	private final List<Object[]> unions = new ArrayList<>();

	private LambdaQuery<?> fastInner;

	private boolean composed;

	/**
	 * @description 注册CTE:WITH name AS
	 *              (内层查询)。内层为独立lambdaQuery(组合时共享参数序号,先装配内层再续号外层),
	 *              外层经fromCte(name)引用;多CTE以逗号串联,CTE可再引用在先CTE
	 * @param name     CTE名称
	 * @param cteQuery 内层查询(不直接执行,仅贡献SQL)
	 */
	public LambdaQuery<T> with(String name, LambdaQuery<?> cteQuery) {
		return with(name, cteQuery, null);
	}

	/**
	 * @description 注册CTE并指定物化hint(materialized仅PG12+及openGauss/金仓/Vastbase/瀚高等同内核库生效:AS
	 *              MATERIALIZED/AS NOT
	 *              MATERIALIZED,其余库忽略不渲染,详见SqlWithAnalysis.supportsCteMaterialized)
	 */
	public LambdaQuery<T> with(String name, LambdaQuery<?> cteQuery, Boolean materialized) {
		requireIdentifier(name, "CTE name");
		if (cteQuery == null) {
			throw new DataAccessException("CTE [" + name + "] requires a non-null inner query");
		}
		if (!cteQuery.translates.isEmpty()) {
			throw new DataAccessException(
					"Lambda CTE inner query cannot define cache translate; set translates on the query that consumes the CTE");
		}
		if (cteQuery == this) {
			throw new DataAccessException("CTE [" + name + "] cannot reference the query that declares it");
		}
		for (CteDef existing : ctes) {
			if (existing.name.equalsIgnoreCase(name)) {
				throw new DataAccessException("Duplicate CTE name [" + name + "]");
			}
		}
		// CTE体必须是完整SELECT..FROM,强制内层与当前查询都走join/SQL通道
		cteQuery.joinContext.forceJoinChannel();
		joinContext.forceJoinChannel();
		ctes.add(new CteDef(name, cteQuery, false, materialized, null));
		composed = true;
		return this;
	}

	/**
	 * @description 注册递归CTE:WITH RECURSIVE name (列清单) AS
	 *              (...)(Oracle/SQLServer递归不带RECURSIVE关键字,按dbType适配)。
	 *              <p>
	 *              columns为CTE列清单:H2等库的递归CTE强制要求列清单(WITH RECURSIVE t(a,b) AS),
	 *              PG/MySQL/SQLServer亦标准支持,故递归CTE应显式给出列名(与内层select别名顺序一致)
	 *              </p>
	 * @param name     CTE名称
	 * @param cteQuery 内层查询(base UNION ALL recursive)
	 * @param columns  CTE列清单,如 "id","pid","name"
	 */
	public LambdaQuery<T> withRecursive(String name, LambdaQuery<?> cteQuery, String... columns) {
		requireIdentifier(name, "CTE name");
		if (cteQuery == null) {
			throw new DataAccessException("Recursive CTE [" + name + "] requires a non-null inner query");
		}
		if (!cteQuery.translates.isEmpty()) {
			throw new DataAccessException(
					"Lambda CTE inner query cannot define cache translate; set translates on the query that consumes the CTE");
		}
		if (cteQuery == this) {
			throw new DataAccessException("Recursive CTE [" + name + "] cannot reference the query that declares it");
		}
		for (CteDef existing : ctes) {
			if (existing.name.equalsIgnoreCase(name)) {
				throw new DataAccessException("Duplicate CTE name [" + name + "]");
			}
		}
		if (columns != null) {
			for (String column : columns) {
				requireIdentifier(column, "CTE column");
			}
		}
		cteQuery.joinContext.forceJoinChannel();
		joinContext.forceJoinChannel();
		ctes.add(new CteDef(name, cteQuery, true, null, columns));
		// update 2026-11-10 递归成员标记移至渲染时动态执行(composeSql对每个递归cte现场标记):
		// 此处静态标记只覆盖调用时已存在的union成员,之后再对cteQuery.union()追加的成员会被漏标,
		// DB2据此不做隐式JOIN改写而报SQLCODE=-345
		composed = true;
		return this;
	}

	/**
	 * @description 递归标记:cteQuery自身是anchor,union拼接的成员及其嵌套组合全部标记为递归成员;
	 *              被标记成员收集进markedMembers,由composeSql在渲染结束后按作用域复位(避免脏标记残留)
	 */
	private void markRecursiveMembers(LambdaQuery<?> cteQuery, List<LambdaQuery<?>> markedMembers,
			List<Boolean> previousRecursiveFlags) {
		for (Object[] u : cteQuery.unions) {
			markRecursiveMemberTree((LambdaQuery<?>) u[1], markedMembers, previousRecursiveFlags);
		}
	}

	/**
	 * update 2026-11-12 递归成员及其嵌套组合的标记树:成员自身的CTE/@fast内层同样属于递归成员
	 * SQL(DB2同样禁显式JOIN,原实现只遍历unions漏标嵌套场景报SQLCODE=-345);
	 * 标记前记录旧状态供栈式恢复;身份去重防共享成员重复记录与循环引用
	 */
	private void markRecursiveMemberTree(LambdaQuery<?> member, List<LambdaQuery<?>> markedMembers,
			List<Boolean> previousRecursiveFlags) {
		if (markedMembers.contains(member)) {
			return;
		}
		previousRecursiveFlags.add(member.joinContext.isRecursiveMember());
		member.joinContext.markRecursiveMember();
		markedMembers.add(member);
		for (CteDef cte : member.ctes) {
			markRecursiveMemberTree(cte.query, markedMembers, previousRecursiveFlags);
		}
		if (member.fastInner != null) {
			markRecursiveMemberTree(member.fastInner, markedMembers, previousRecursiveFlags);
		}
		if (member.composed) {
			for (Object[] u : member.unions) {
				markRecursiveMemberTree((LambdaQuery<?>) u[1], markedMembers, previousRecursiveFlags);
			}
		}
	}

	/**
	 * @description 外层FROM引用CTE(旁路实体表名,列解析走结果类型VO的EntityMeta);触发join/SQL通道
	 */
	public LambdaQuery<T> fromCte(String name) {
		requireIdentifier(name, "CTE name");
		joinContext.registerFrom(getEntityClass());
		joinContext.setFromRawSource(name);
		joinContext.forceJoinChannel();
		composed = true;
		return this;
	}

	/**
	 * @description @fast分页下推派生表:FROM @fast(内层sql) 别名——内层先分页取pageSize条再被外层join,
	 *              复用sqltoy既有@fast机制(分页下推+count用内层简化SQL);内层为独立lambdaQuery(过滤+排序),
	 *              外层列/关联经结果类型VO字段引用派生表列
	 * @param inner 内层查询(被分页下推)
	 * @param alias 派生表别名
	 */
	public LambdaQuery<T> fromFast(LambdaQuery<?> inner, String alias) {
		if (inner == null) {
			throw new DataAccessException("fromFast requires a non-null inner query");
		}
		if (inner == this) {
			throw new DataAccessException("fromFast inner query cannot be the outer query itself");
		}
		if (!inner.translates.isEmpty()) {
			throw new DataAccessException(
					"Lambda fromFast inner query cannot define cache translate; set translates on the outer query");
		}
		requireIdentifier(alias, "fromFast alias");
		// update 2026-12-28 派生表别名不得占用exists子查询别名命名域(sqN)或EXISTS改写的sqd:
		// 否则内层子查询别名遮蔽外层FROM别名,OuterRef关联恒真,静默产出错误结果
		if (alias.matches("(?i)sq\\d+") || "sqd".equalsIgnoreCase(alias)) {
			throw new DataAccessException("fromFast alias [" + alias
					+ "] collides with the exists sub-query alias namespace (sqN/sqd); choose another alias");
		}
		// update 2026-12-28 registerFrom先行(可因from已登记/assembled抛错),成功后才强制内层通道并赋值fastInner(G3):
		// 此前inner.forceJoinChannel+fastInner赋值先于registerFrom,失败时fastInner已被静默替换,重试渲染错误的内层
		joinContext.registerFrom(getEntityClass(), alias);
		// @fast内层必须是完整SELECT..FROM(被分页下推的子查询),强制走join/SQL通道
		inner.joinContext.forceJoinChannel();
		this.fastInner = inner;
		joinContext.forceJoinChannel();
		composed = true;
		return this;
	}

	/**
	 * @description UNION组合(去重):(本查询) UNION (other);两侧须映射同一结果类型,参数序号组合时统一续号;
	 *              union要求两侧都是完整SELECT,故同时把当前查询与分支强制切换到join/SQL通道。
	 *              注意:根构建器上的orderBy/last作用于整个union结果(追加在union之后);
	 *              分支构建器上的orderBy/last作用于该分支(SQLServer用派生表包裹)
	 */
	public LambdaQuery<T> union(LambdaQuery<?> other) {
		return addUnion("UNION", other);
	}

	/**
	 * @description UNION
	 *              ALL组合(不去重,更快);count可复用sqltoy的union-all-count优化,排序/limit语义同union
	 */
	public LambdaQuery<T> unionAll(LambdaQuery<?> other) {
		return addUnion("UNION ALL", other);
	}

	private LambdaQuery<T> addUnion(String connector, LambdaQuery<?> other) {
		if (other == null) {
			throw new DataAccessException("union requires a non-null other query");
		}
		if (other == this) {
			throw new DataAccessException("union cannot combine a query with itself");
		}
		if (!other.translates.isEmpty()) {
			throw new DataAccessException(
					"Lambda union branch cannot define cache translate; set translates on the root query so the final result set is translated once");
		}
		// union两侧都必须是完整SELECT..FROM,否则组合后的SQL不合法
		joinContext.forceJoinChannel();
		other.joinContext.forceJoinChannel();
		unions.add(new Object[] { connector, other });
		composed = true;
		return this;
	}

	/**
	 * @description CTE名称/派生表别名必须是普通标识符,避免原始文本拼入SQL造成注入或语法错误
	 */
	private static String requireIdentifier(String value, String what) {
		if (value == null || !value.matches("[A-Za-z_][A-Za-z0-9_]*")) {
			throw new DataAccessException(what + " must be a plain identifier but got: " + value);
		}
		return value;
	}

	@Override
	public String getSql() {
		// update 2026-12-28 复用残留守卫(渲染chokepoint,覆盖终端与组合成员渲染):单表形态已装配OuterRef
		// (表名限定)后再切join/SQL通道(如执行后追加select(JoinCol)、或被union强制切通道),别名FROM下表名限定失效;
		// 响亮拒绝,避免复用构建器中途切通道产出坏SQL
		if (isJoinMode() && hasSingleTableOuterRef()) {
			throw new DataAccessException(
					"Lambda query cannot switch to the join/SQL channel after exists/OuterRef conditions were assembled in single-table form; "
							+ "the table-qualified outer reference would be invalid under an aliased FROM. Build a fresh query for the join channel");
		}
		if (composed) {
			return composeSql();
		}
		// 向join渲染层注入执行库类型,供DB2递归成员等方言分支判定;非join通道无需注入
		if (joinContext != null && joinContext.isJoinChannel()) {
			joinContext.applyDbType(resolveDbType());
		}
		return super.getSql();
	}

	@Override
	public Map<String, Object> getParams() {
		if (!composed) {
			return super.getParams();
		}
		Map<String, Object> merged = new LinkedHashMap<>();
		for (CteDef cte : ctes) {
			SegmentList.mergeParams(merged, cte.query.getParams());
		}
		if (fastInner != null) {
			SegmentList.mergeParams(merged, fastInner.getParams());
		}
		SegmentList.mergeParams(merged, super.getParams());
		for (Object[] u : unions) {
			SegmentList.mergeParams(merged, ((LambdaQuery<?>) u[1]).getParams());
		}
		return merged;
	}

	/**
	 * @description 组合SQL:[WITH name AS [MATERIALIZED] (inner)... ] mainSql [ UNION
	 *              [ALL] (other)...][ORDER BY
	 *              ...][last]。union根的排序/limit必须位于整个union之后,
	 *              且只能引用输出列(不使用分支表别名);分支自带排序/limit时按方言包裹成完整的查询表达式
	 */
	private String composeSql() {
		int dbType = resolveDbType();
		joinContext.applyDbType(dbType);
		// update 2026-11-10 向成员下发执行库类型,但只允许在本次渲染作用域内有效:
		// 成员经create()构建未bind dao时自身解析为-1,方言分支(DB2递归成员隐式JOIN/ClickHouse UNION
		// DISTINCT/RECURSIVE关键字)会静默失配,故由外层下发;但成员实例可能被复用(独立执行、换
		// dataSource、被另一库的组合再次渲染),长期留在实例上的旧库类型会压过成员自身的dao/dataSource
		// 解析,因此渲染结束必须归还(见finally)
		// update 2026-11-12 栈式保存/恢复:成员可能同时被外层union与内层CTE共享引用,内层渲染
		// 结束须恢复外层已下发的值(而非无条件置null),否则外层随后渲染该成员回落-1方言失配
		List<LambdaQuery<?>> propagatedMembers = new ArrayList<>(2);
		List<Integer> previousDbTypes = new ArrayList<>(2);
		if (dbType >= 0) {
			// update 2026-11-12 评审R4:同一实例同层同时出现在ctes与unions时按身份去重,
			// 否则previousDbTypes记录到中间态,正向恢复会残留最后一次下发的dbType
			for (CteDef cte : ctes) {
				if (!propagatedMembers.contains(cte.query)) {
					propagatedMembers.add(cte.query);
					previousDbTypes.add(cte.query.propagatedDbType);
					cte.query.propagateDbType(dbType);
				}
			}
			for (Object[] u : unions) {
				LambdaQuery<?> member = (LambdaQuery<?>) u[1];
				if (!propagatedMembers.contains(member)) {
					propagatedMembers.add(member);
					previousDbTypes.add(member.propagatedDbType);
					member.propagateDbType(dbType);
				}
			}
			if (fastInner != null && !propagatedMembers.contains(fastInner)) {
				propagatedMembers.add(fastInner);
				previousDbTypes.add(fastInner.propagatedDbType);
				fastInner.propagateDbType(dbType);
			}
		}
		List<LambdaQuery<?>> recursiveMarkedMembers = new ArrayList<>(2);
		List<Boolean> previousRecursiveFlags = new ArrayList<>(2);
		try {
			return composeSqlBody(dbType, recursiveMarkedMembers, previousRecursiveFlags);
		} finally {
			for (int i = 0, n = propagatedMembers.size(); i < n; i++) {
				propagatedMembers.get(i).propagatedDbType = previousDbTypes.get(i);
			}
			// 递归成员标记与dbType下发同为渲染作用域:成员可能被复用为独立DB2外连接查询,
			// 残留的recursiveMember会误触隐式JOIN守卫(外连接抛错/内连接静默改逗号连接),故渲染结束复位;
			// 共享成员被内层标记时恢复外层标记前的状态(栈式),不能无条件清除外层已下发的标记
			for (int i = 0, n = recursiveMarkedMembers.size(); i < n; i++) {
				if (previousRecursiveFlags.get(i)) {
					recursiveMarkedMembers.get(i).joinContext.markRecursiveMember();
				} else {
					recursiveMarkedMembers.get(i).joinContext.clearRecursiveMember();
				}
			}
		}
	}

	/**
	 * @description 组合sql渲染主体,dbType已由{@link #composeSql()}解析并向成员下发
	 * @param dbType                 本次渲染使用的执行库类型
	 * @param recursiveMarkedMembers 收集本次渲染标记的递归成员,供composeSql在finally按作用域复位
	 */
	private String composeSqlBody(int dbType, List<LambdaQuery<?>> recursiveMarkedMembers,
			List<Boolean> previousRecursiveFlags) {
		// @fast内层SQL在下发作用域内惰性渲染:此时fastInner.propagatedDbType已由外层置好,
		// 未bind内层据外层执行库类型渲染方言分支(DB2递归成员隐式JOIN/CH UNION DISTINCT/RECURSIVE关键字)
		if (fastInner != null) {
			joinContext.setFromRawSource("@fast(" + fastInner.getSql() + ")");
		}
		StringBuilder sb = new StringBuilder();
		if (!ctes.isEmpty()) {
			// WITH必须位于语句位置0:sqltoy靠SqlWithAnalysis/hasWith从文本检测WITH以在count/分页时把WITH剥离到包裹外,
			// 前导分号会破坏该检测;SQLServer单条语句以WITH开头本就不需要前置分号(分号要求仅针对WITH前尚有未结束语句的批处理)
			sb.append("WITH ");
			boolean anyRecursive = ctes.stream().anyMatch(c -> c.recursive);
			// DB2(20)不支持RECURSIVE关键字,递归CTE只能用WITH t(cols)
			// AS(...)(真库实测SQLCODE=-104/SQLSTATE=42601)
			if (anyRecursive && dbType != DBType.ORACLE && dbType != DBType.ORACLE11 && dbType != DBType.SQLSERVER
					&& dbType != DBType.DB2) {
				sb.append("RECURSIVE ");
			}
			for (int i = 0; i < ctes.size(); i++) {
				CteDef cte = ctes.get(i);
				if (i > 0) {
					sb.append(", ");
				}
				// update 2026-11-10 渲染时动态标记递归成员(markRecursiveMember幂等):
				// 覆盖withRecursive调用之后追加的union成员,否则DB2隐式JOIN改写漏标
				if (cte.recursive) {
					markRecursiveMembers(cte.query, recursiveMarkedMembers, previousRecursiveFlags);
				}
				sb.append(cte.name);
				// 递归CTE列清单(H2等强制):WITH RECURSIVE t(a,b) AS
				if (cte.columns != null && cte.columns.length > 0) {
					sb.append(" (").append(String.join(", ", cte.columns)).append(")");
				}
				sb.append(" AS ");
				// update 2026-10-18
				// 物化hint门禁与SqlWithAnalysis白名单单一事实源对齐:PG12+及openGauss/金仓/Vastbase/瀚高(真库实测支持)才渲染MATERIALIZED,其余库忽略(不渲染即不报错)
				if (cte.materialized != null && SqlWithAnalysis.supportsCteMaterialized(dbType)) {
					sb.append(cte.materialized ? "MATERIALIZED " : "NOT MATERIALIZED ");
				}
				sb.append("(").append(cte.query.getSql()).append(")");
			}
			sb.append(" ");
		}
		if (unions.isEmpty()) {
			sb.append(super.getSql());
			return sb.toString();
		}
		// union根排序/limit:从首分支剥离,统一追加到union之后,交给sqltoy的count/分页二次包装处理
		boolean hasTail = hasOrderByOrLastSql();
		sb.append(hasTail ? joinContext.getSql(getWhereSql(), getGroupByColumns(), getHavingCondition(), null, null)
				: super.getSql());
		int branchIndex = 0;
		for (Object[] u : unions) {
			branchIndex++;
			LambdaQuery<?> unionQuery = (LambdaQuery<?>) u[1];
			String branchSql = unionQuery.getSql();
			// 分支自带order/last时必须包裹成完整查询表达式;分支自含CTE时也需包裹(CTE不能直接跟在union后)
			if (unionQuery.hasOrderByOrLastSql() || unionQuery.hasCte()) {
				branchSql = wrapUnionBranch(unionQuery, branchSql, branchIndex, dbType);
			}
			// ClickHouse 26 的 union_default_mode 为空设置,裸 UNION
			// 被拒(EXPECTED_ALL_OR_DISTINCT,真库实测),
			// 需显式渲染 UNION DISTINCT;UNION ALL 语义不受影响
			String connector = (String) u[0];
			if (dbType == DBType.CLICKHOUSE && "UNION".equals(connector)) {
				connector = "UNION DISTINCT";
			}
			sb.append(" ").append(connector).append(" ").append(branchSql);
		}
		if (hasTail) {
			sb.append(" ").append(getOrderByTailSql());
		}
		return sb.toString();
	}

	/**
	 * @description union分支包裹:普通库用括号;SQLServer不允许set操作数直接带括号且派生表内order by
	 *              必须伴随TOP/OFFSET,故用派生表包裹并复用sqltoy的legalizeDerivedInnerSql补齐offset
	 *              0
	 */
	private String wrapUnionBranch(LambdaQuery<?> branch, String branchSql, int branchIndex, int dbType) {
		if (dbType != DBType.SQLSERVER) {
			return "(" + branchSql + ")";
		}
		if (branch.hasCte()) {
			throw new DataAccessException("SQL Server does not allow a CTE inside a union branch; "
					+ "move the WITH definition to the outer query or execute the branch separately");
		}
		return "SELECT * FROM (" + SqlServerDialectUtils.legalizeDerivedInnerSql(branchSql) + ") ub" + branchIndex;
	}

	/**
	 * @return 执行库类型(未绑定dao时-1,WITH按通用形态渲染)
	 */
	private int resolveDbType() {
		// update 2026-11-10 渲染作用域内由外层组合下发的执行库类型优先:成员与外层在同一连接上执行,
		// 外层解析出的dbType对成员同样成立(且覆盖成员自身未bind的-1);作用域外该值为null,回落自身解析
		if (propagatedDbType != null) {
			return propagatedDbType;
		}
		if (dao == null) {
			// update 2026-11-10 未bind dao时执行库类型未知,方言分支(RECURSIVE关键字/DB2递归成员隐式JOIN/
			// ClickHouse UNION DISTINCT等)按非特殊库兜底渲染;执行链路必须bind(bind后dbType注入),
			// 一次性warn提示避免静默
			if (!unboundDbTypeWarned) {
				unboundDbTypeWarned = true;
				logger.warn("LambdaQuery created via create() without bind(dao): dbType is unknown, "
						+ "dialect-specific rendering (RECURSIVE keyword/DB2 recursive member implicit join/"
						+ "ClickHouse UNION DISTINCT) falls back to default; bind before execute");
			}
			return -1;
		}
		// 显式dataSource优先:多数据源/异构库场景下WITH RECURSIVE与MATERIALIZED的门禁必须按实际执行库判断
		DataSource target = (dataSource != null) ? dataSource : dao.getDataSource();
		return DataSourceUtils.getDBType(dao.getSqlToyContext(), target);
	}

	/**
	 * @description update 2026-11-10 外层组合在渲染期向成员下发执行库类型:成员可能经create()构建未bind dao
	 *              (assemble级联了metaLoader但dao/dbType不级联),其resolveDbType为-1会使方言分支
	 *              (DB2递归成员隐式JOIN/ClickHouse UNION DISTINCT)静默失配;成员自身的composeSql会
	 *              继续向更深层成员下发(递归覆盖)。调用方(composeSql)负责渲染结束后将值归零, 不得在渲染作用域外长期保留
	 */
	private void propagateDbType(int dbType) {
		this.propagatedDbType = dbType;
	}

	/**
	 * @description 左连接,须紧跟on()完成关联;首次调用即切换为join通道
	 */
	public JoinOn leftJoin(Class<?> entityClass) {
		return new JoinOn(SqlKeyword.LEFT_JOIN, entityClass);
	}

	/**
	 * @description 右连接,须紧跟on()完成关联
	 */
	public JoinOn rightJoin(Class<?> entityClass) {
		return new JoinOn(SqlKeyword.RIGHT_JOIN, entityClass);
	}

	/**
	 * @description 内连接,须紧跟on()完成关联
	 */
	public JoinOn innerJoin(Class<?> entityClass) {
		return new JoinOn(SqlKeyword.INNER_JOIN, entityClass);
	}

	/**
	 * @description 查询结果去重:单表通道转EntityQuery.distinct(),join通道渲染SELECT DISTINCT
	 * @return 自身
	 */
	public LambdaQuery<T> distinct() {
		this.distinct = true;
		return this;
	}

	public boolean isDistinct() {
		return distinct;
	}

	/**
	 * @description 设置分页优化配置(仅对findPage生效):并行count、count缓存keep-alive(aliveSeconds)、
	 *              缓存容量(aliveMax)、零计数跳过(skipZeroCount)等,复用sqltoy既有{@link PageOptimize};
	 *              不设置时用全局SqlToyConfig.pageOptimize。单表通道经EntityQuery透传、join通道经QueryExecutor透传
	 * @param pageOptimize 分页优化配置,如 new
	 *                     PageOptimize().parallel(true).aliveSeconds(120)
	 * @return 自身
	 */
	public LambdaQuery<T> pageOptimize(PageOptimize pageOptimize) {
		this.pageOptimize = pageOptimize;
		return this;
	}

	public PageOptimize getPageOptimize() {
		return pageOptimize;
	}

	/**
	 * @description 设置自定义精简count
	 *              SQL(仅join/SQL通道的findPage生效):分页算总数时用它替代包裹整条查询SQL的自动count,
	 *              对应sqltoy的count-sql配置;比@fast内层count仍不够精简的极特殊场景使用。
	 *              单表通道走EntityQuery的实体count,无法承载自定义count SQL,设置后在单表findPage会快速失败
	 * @param countSql 精简的count SQL,如 select count(1) from table_a where status=:p1
	 * @return 自身
	 */
	public LambdaQuery<T> countSql(String countSql) {
		this.countSql = countSql;
		return this;
	}

	/**
	 * @description 按select别名排序(升序),用于分组聚合结果按聚合列排序,如orderByAsc("userCount");
	 *              仅join通道有效(单表通道无列别名),别名须为普通标识符
	 * @param alias select中as定义的别名
	 * @return 自身
	 */
	public LambdaQuery<T> orderByAsc(String alias) {
		return orderByAlias(true, alias);
	}

	/**
	 * @description 按select别名排序(降序),见{@link #orderByAsc(String)}
	 * @param alias select中as定义的别名
	 * @return 自身
	 */
	public LambdaQuery<T> orderByDesc(String alias) {
		return orderByAlias(false, alias);
	}

	private LambdaQuery<T> orderByAlias(boolean isAsc, String alias) {
		if (alias == null || !alias.matches("[A-Za-z_][A-Za-z0-9_]*")) {
			throw new DataAccessException("Order-by alias must be a plain identifier but got: " + alias);
		}
		aliasOrderUsed = true;
		// 延迟装配,保证与lambda orderBy的调用顺序一致
		return addAssembler(resolver -> appendSqlSegments(SqlKeyword.ORDER_BY, () -> alias,
				isAsc ? SqlKeyword.ASC : SqlKeyword.DESC));
	}

	/**
	 * @description 指定查询字段,属性名形式(单表通道与join通道通用)
	 * @param columns 查询字段引用
	 * @return 自身
	 */
	@SafeVarargs
	public final LambdaQuery<T> select(LambdaFn<T, ?>... columns) {
		if (columns != null && columns.length > 0) {
			// update 2026-12-28 先全量校验/解析后提交(G5):此前循环内逐个add,null或解析失败时前面列已注入
			// selectFields致部分投影残留;先解析到临时列表,全部成功才addAll
			List<String> props = new ArrayList<>(columns.length);
			for (LambdaFn<T, ?> column : columns) {
				if (column == null) {
					throw new DataAccessException("select columns must not contain null elements");
				}
				props.add(LambdaUtils.extractProperty(column));
			}
			selectFields.addAll(props);
		}
		return this;
	}

	/**
	 * @description 缺省输出主表全部字段(别名.列 AS 属性),可与select(JoinCol...)的额外列并存
	 *              (主表字段在前,额外列在后);不调用本方法且未指定select时,结果类型参与join 同样缺省查其全部字段
	 * @return 自身
	 */
	public LambdaQuery<T> selectAll() {
		joinContext.markSelectAll();
		return this;
	}

	/**
	 * @description 将某个被join实体的全部字段以"别名.列 AS 属性"并入select(补sqltoy-plus
	 *              select(mappingClass,...)的能力),可与selectAll()/select(JoinCol...)叠加;
	 *              该实体须参与join(装配期校验),与主表重复时自动跳过避免重复列
	 * @param entityClass 被join的实体
	 * @return 自身
	 */
	public LambdaQuery<T> selectAll(Class<?> entityClass) {
		if (entityClass == null) {
			throw new DataAccessException("selectAll entityClass must not be null");
		}
		joinContext.markSelectAll(entityClass);
		return this;
	}

	/**
	 * @description 缺省输出主表全部字段并排除指定字段(别名.列 AS 属性),可与select(JoinCol...)额外列并存;
	 *              排除字段引用须属于主表实体(结果类型与主表不同时,排除的是主表字段,装配期校验)
	 * @param excludeColumns 需要排除的字段定义
	 * @return 自身
	 */
	public LambdaQuery<T> selectAll(ExcludeCols<?> excludeColumns) {
		if (excludeColumns == null) {
			throw new DataAccessException("selectAll(ExcludeCols) requires non-null exclude columns");
		}
		joinContext.markSelectAll(excludeColumns);
		for (LambdaFn<?, ?> column : excludeColumns.getColumns()) {
			excludeFields.add(LambdaUtils.extractProperty(column));
		}
		return this;
	}

	/**
	 * @return 排除字段名列表(单表通道转unselect)
	 */
	public List<String> getExcludeFields() {
		return excludeFields;
	}

	/**
	 * @description 以聚合/别名列定义查询字段(JoinCol.count/sum/avg/min/max/distinct().as()),
	 *              存在本类定义时走join通道;结果别名用于查询结果对象按属性名映射
	 * @param columns 查询列定义
	 * @return 自身
	 */
	public LambdaQuery<T> select(JoinCol... columns) {
		// update 2026-12-28 登记期前置守卫:单表形态已装配OuterRef后,select(JoinCol)会切join通道使表名限定
		// OuterRef失效;在注入前拒绝(而非渲染期),避免注入的select列无移除API致构建器永久不可用,拒绝后仍可单表复用
		if (columns != null && columns.length > 0 && hasSingleTableOuterRef() && !isJoinMode()) {
			throw new DataAccessException(
					"Lambda query cannot switch to the join/SQL channel after exists/OuterRef conditions were assembled in single-table form; "
							+ "the table-qualified outer reference would be invalid under an aliased FROM. Build a fresh query for the join channel");
		}
		if (columns != null && columns.length > 0) {
			// update 2026-12-28 先全量校验后提交(G4):此前循环内逐个addSelectColumn,null元素时前面列已注入
			// selectColumns致部分投影残留;先校验全部非null,再统一提交
			for (JoinCol column : columns) {
				if (column == null) {
					throw new DataAccessException("select columns must not contain null elements");
				}
			}
			for (JoinCol column : columns) {
				joinContext.addSelectColumn(column);
			}
		}
		return this;
	}

	/**
	 * @return select指定的查询属性名列表
	 */
	public List<String> getSelectFields() {
		return selectFields;
	}

	/**
	 * @description 指定编程式缓存翻译,参数模型与EntityQuery/QueryExecutor的translates一致:
	 *              <p>
	 *              单表通道:keyColumn为实体属性名,框架自动追加"keyColumn as
	 *              column"查询列,翻译结果写入column属性;
	 *              </p>
	 *              <p>
	 *              join/SQL通道:仅支持结果列原地翻译,column须为select结果列别名(该列原始值即缓存key),
	 *              keyColumn须省略或与column相同;需要key到column的映射时,请在select中用
	 *              JoinCol.of(key属性).as(column)显式产出该列
	 *              </p>
	 *              <p>
	 *              只作用于数据查询:count 不携带翻译;findColumns/聚合终端不支持;exists 走 top1 数据查询故与
	 *              find 同口径
	 *              </p>
	 * @param translates 翻译定义
	 * @return 自身
	 */
	public LambdaQuery<T> translates(Translate... translates) {
		if (translates == null || translates.length == 0) {
			return this;
		}
		// update 2026-12-28 先全量校验后提交(G9):此前循环内逐个clone.add,null或缺cache/column时首项已残留
		// 致后续find携带非预期翻译;先校验全部,再统一clone提交
		for (Translate translate : translates) {
			if (translate == null) {
				throw new DataAccessException("Lambda translates must not contain null elements");
			}
			TranslateExtend extend = translate.getExtend();
			if (StringUtil.isBlank(extend.cache) || StringUtil.isBlank(extend.column)) {
				throw new DataAccessException("Lambda translate requires cacheName=[" + extend.cache + "] and column=["
						+ extend.column + "]!");
			}
		}
		for (Translate translate : translates) {
			this.translates.add(translate.clone());
		}
		return this;
	}

	/**
	 * @description 字段引用形式的缓存翻译(单表最常用):key属性值翻译后写入target属性, 框架自动补充"key as target"查询列
	 * @param cacheName 缓存名称(须在translate配置中定义)
	 * @param key       作为缓存key的属性引用
	 * @param target    承接翻译结果的属性引用
	 * @return 自身
	 */
	public LambdaQuery<T> translate(String cacheName, LambdaFn<T, ?> key, LambdaFn<T, ?> target) {
		if (key == null || target == null) {
			throw new DataAccessException("Lambda translate requires non-null key and target column references");
		}
		return translate(cacheName, LambdaUtils.extractProperty(key), LambdaUtils.extractProperty(target));
	}

	/**
	 * @description 同列缓存翻译:该列原始值作为缓存key并原地替换为翻译值(不新增列);
	 *              单表与join通道均可用,join通道要求该列已在select结果中
	 * @param cacheName 缓存名称
	 * @param column    待翻译的属性引用
	 * @return 自身
	 */
	public LambdaQuery<T> translate(String cacheName, LambdaFn<T, ?> column) {
		if (column == null) {
			throw new DataAccessException("Lambda translate column reference must not be null");
		}
		String field = LambdaUtils.extractProperty(column);
		return translate(cacheName, field, field);
	}

	private LambdaQuery<T> translate(String cacheName, String keyProperty, String targetProperty) {
		if (StringUtil.isBlank(cacheName)) {
			throw new DataAccessException("Lambda translate cacheName must not be blank");
		}
		if (StringUtil.isBlank(keyProperty) || StringUtil.isBlank(targetProperty)) {
			throw new DataAccessException("Lambda translate key/target property must not be blank");
		}
		return translates(new Translate(cacheName).setKeyColumn(keyProperty).setColumn(targetProperty));
	}

	/**
	 * @return 编程式缓存翻译定义(只读视图,修改请通过translates/translate)
	 */
	public List<Translate> getTranslates() {
		// update 2026-11-22 返回不可变视图:此前直接暴露内部List,调用方可绕过translates()的
		// clone/校验直接添加未校验对象,或clear()破坏union/CTE的"分支不得携带翻译"约束
		return Collections.unmodifiableList(translates);
	}

	/**
	 * @return 克隆后的翻译定义(供单表/join通道各自持有,避免执行期改写污染构建器)
	 */
	Translate[] cloneTranslates() {
		Translate[] result = new Translate[translates.size()];
		for (int i = 0; i < result.length; i++) {
			result[i] = translates.get(i).clone();
		}
		return result;
	}

	private void validateJoinTranslates() {
		TranslateExtend extend;
		for (Translate translate : translates) {
			extend = translate.getExtend();
			if (StringUtil.isNotBlank(extend.keyColumn) && !sameTranslateColumn(extend.keyColumn, extend.column)) {
				throw new DataAccessException("Lambda join channel cannot translate key column [" + extend.keyColumn
						+ "] into [" + extend.column
						+ "]: select the raw key with the target alias first (select(JoinCol.of(...).as(\""
						+ extend.column + "\")), then use translates(new Translate(cache).setColumn(\"" + extend.column
						+ "\"))");
			}
			// update 2026-11-22 同列翻译目标列须在join投影中,否则翻译静默no-op(结果集无该列,属性落空)→快速失败
			if (!joinContext.isSelectColumnProjected(extend.column)) {
				throw new DataAccessException("Lambda join channel translate column [" + extend.column
						+ "] is not in the select projection; select it first (select(JoinCol.of(...).as(\""
						+ extend.column + "\"))) so the in-place translate hits a result column");
			}
		}
	}

	private static boolean sameTranslateColumn(String keyColumn, String column) {
		if (keyColumn.equalsIgnoreCase(column)) {
			return true;
		}
		// 单表同列翻译执行后column可能已被改写为库列名(驼峰/下划线差异),按去除下划线的归一形态再判一次
		return keyColumn.replace("_", "").equalsIgnoreCase(column.replace("_", ""));
	}

	/**
	 * update 2026-11-22 判断翻译目标列是否在显式投影中(selectFields为属性名);空投影视为全选(同列翻译原地命中)。
	 * 按去除下划线+小写归一匹配,与sameTranslateColumn同口径(驼峰/下划线差异)
	 */
	private boolean isProjectedField(String column) {
		if (StringUtil.isBlank(column)) {
			return false;
		}
		String norm = column.replace("_", "").toLowerCase(java.util.Locale.ROOT);
		for (String field : selectFields) {
			if (field != null && field.replace("_", "").toLowerCase(java.util.Locale.ROOT).equals(norm)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * @return 查询全部符合条件的记录
	 */
	public List<T> find() {
		prepareExecution();
		if (isJoinMode()) {
			return (List<T>) joinQuery(true).find();
		}
		return dao.findEntity(getEntityClass(), LambdaConvert.toEntityQuery(this));
	}

	/**
	 * @return 查询单条记录:无匹配返回null,匹配多条视为查询条件存在缺陷,抛出DataAccessException
	 */
	public T getOne() {
		List<T> results = find();
		if (results == null || results.isEmpty()) {
			return null;
		}
		if (results.size() > 1) {
			throw new DataAccessException("Lambda getOne matched " + results.size()
					+ " records (expected 0 or 1); multiple matches indicate a flawed query condition. Check the condition uniqueness or use find() instead");
		}
		return results.get(0);
	}

	/**
	 * @return 按当前orderBy取首条记录,无匹配返回null;不校验是否多条(需要严格单条语义请用getOne)
	 */
	public T getFirst() {
		List<T> results = findTop(1);
		return (results == null || results.isEmpty()) ? null : results.get(0);
	}

	/**
	 * @description 查询单列并以列表返回;仅支持单表实体通道,结果按当前排序返回。 适合select
	 *              max/min之外的普通列取数;聚合标量后续单独提供
	 * @param column 单列属性引用
	 * @return 单列值列表
	 */
	public <R> List<R> findColumns(LambdaFn<T, R> column) {
		if (column == null) {
			throw new DataAccessException("Lambda findColumns column must not be null");
		}
		if (!translates.isEmpty()) {
			throw new DataAccessException(
					"Lambda findColumns returns raw column values without VO property mapping and does not support cache translate; use find() with translate(...) instead");
		}
		if (isJoinMode()) {
			throw new DataAccessException(
					"Lambda findColumns only supports the single-table entity channel; for join use select(JoinCol...) + find");
		}
		if (!selectFields.isEmpty()) {
			throw new DataAccessException(
					"Lambda findColumns cannot be combined with explicit select(...); call it on a fresh query or use find()");
		}
		select(column);
		List<T> rows;
		try {
			rows = find();
		} finally {
			// 终端方法注入的select列只对本次取数有效,执行后还原,避免复用构建器时静默只查单列
			selectFields.remove(selectFields.size() - 1);
		}
		List<R> values = new ArrayList<>(rows.size());
		for (T row : rows) {
			values.add(column.apply(row));
		}
		return values;
	}

	/**
	 * @description 查询单列单值:无匹配返回null,匹配多条抛出DataAccessException(与getOne一致);
	 *              仅支持单表实体通道,聚合max/min请使用后续的聚合终端
	 * @param column 单列属性引用
	 * @return 单值
	 */
	public <R> R getScalar(LambdaFn<T, R> column) {
		List<R> values = findColumns(column);
		if (values.size() > 1) {
			throw new DataAccessException("Lambda getScalar matched " + values.size()
					+ " records (expected 0 or 1); multiple matches indicate a flawed query condition. Check the condition uniqueness or use findColumns instead");
		}
		return values.isEmpty() ? null : values.get(0);
	}

	/**
	 * @description 聚合max,返回属性类型对应的值;无记录返回null
	 * @param column 聚合列
	 * @return max值
	 */
	@SuppressWarnings("unchecked")
	public <R> R max(LambdaFn<T, R> column) {
		return aggregate(JoinCol.max(column), (Class<R>) propertyType(column));
	}

	/**
	 * @description 聚合min,返回属性类型对应的值;无记录返回null
	 * @param column 聚合列
	 * @return min值
	 */
	@SuppressWarnings("unchecked")
	public <R> R min(LambdaFn<T, R> column) {
		return aggregate(JoinCol.min(column), (Class<R>) propertyType(column));
	}

	/**
	 * @description 聚合sum,统一返回BigDecimal;无记录返回null
	 * @param column 聚合列
	 * @return sum值
	 */
	public BigDecimal sum(LambdaFn<T, ?> column) {
		return aggregate(JoinCol.sum(column), BigDecimal.class);
	}

	/**
	 * @description 聚合avg,统一返回BigDecimal;无记录返回null
	 * @param column 聚合列
	 * @return avg值
	 */
	public BigDecimal avg(LambdaFn<T, ?> column) {
		return aggregate(JoinCol.avg(column), BigDecimal.class);
	}

	/**
	 * 聚合终端:select子句只放一个聚合列,走SQL通道取第一行第一列;
	 * 注入的聚合列只对本次取数有效,执行后还原,复用构建器不受污染
	 */
	private <R> R aggregate(JoinCol column, Class<R> resultType) {
		requireDao();
		if (!translates.isEmpty()) {
			throw new DataAccessException(
					"Lambda aggregate terminals (max/min/sum/avg) do not support cache translate; aggregate the raw values instead");
		}
		if (!selectFields.isEmpty() || joinContext.hasSelectColumns() || joinContext.isSelectAll()) {
			throw new DataAccessException(
					"Lambda aggregate cannot be combined with select(...) / select(JoinCol...) / selectAll(); call it on a fresh query");
		}
		if (isComposed()) {
			throw new DataAccessException(
					"Lambda aggregate cannot be combined with union/with (composed queries); aggregate each branch first");
		}
		// update 2026-12-27 先按构建器当前真实通道完成条件装配,再注入聚合列:
		// 1、groupBy/having/orderBy守卫在注入前判断,被拒绝的路径不留残留
		// 2、条件片段的列名形态(单表无别名/join别名限定)在装配时固化;单表查询若在注入聚合列后才装配,
		//    条件会固化成带别名形态,还原聚合列回到单表通道后复用即报列不存在
		assemble(dao::getEntityMeta);
		// 标量聚合按定义只返回一行;groupBy/having会让结果变成多行,必须在执行前拒绝
		if (getGroupByColumns() != null || getHavingCondition() != null) {
			throw new DataAccessException(
					"Lambda aggregate cannot be combined with groupBy/having; use select(JoinCol...) + find() for grouped aggregates");
		}
		// 标量聚合只返回一行,orderBy对聚合结果无意义且排序列非聚合列时生成非法SQL,必须在执行前拒绝
		if (getOrderByColumns() != null) {
			throw new DataAccessException(
					"Lambda aggregate cannot be combined with orderBy; max/min/sum/avg return a single row and do not accept orderBy");
		}
		// update 2026-12-28 单表聚合不注入聚合列、不切join通道,直接按单表形态渲染标量SQL:
		// 条件已按单表形态装配(普通列无别名、exists内OuterRef为表名限定),若注入聚合列切到join通道,
		// FROM会带上别名,表名限定的OuterRef即失效(真库报列不存在);不切通道则形态天然一致,
		// 且无select注入/还原,构建器零残留
		if (!isJoinMode()) {
			return aggregateSingleTable(column, resultType);
		}
		select(column);
		try {
			// 聚合列已注入,补齐SQL通道(join上下文)的装配;条件已装配完毕,重复装配无副作用
			assemble(dao::getEntityMeta);
			return dao.query().dataSource(getDataSource()).sql(getSql())
					.entity((Serializable) new IgnoreKeyCaseMap(getParams())).getValue(resultType);
		} finally {
			// 终端方法注入的select列只对本次取数有效,执行后还原(与findColumns同口径):
			// 此前聚合列残留使构建器被永久切到SQL通道,之后find()返回空壳实体、count()=1、exists()恒true
			joinContext.removeLastSelectColumn();
		}
	}

	/**
	 * update 2026-12-28 单表标量聚合:SELECT MAX(列) FROM 表 [WHERE 条件] [last],不带别名,
	 * 与单表形态装配的条件(含exists内表名限定的OuterRef)完全一致;不触碰join上下文,构建器零残留
	 */
	private <R> R aggregateSingleTable(JoinCol column, Class<R> resultType) {
		FieldNature nature = LambdaUtils.extractNature(column.getColumn());
		if (!getEntityClass().equals(nature.entityClass())) {
			throw new DataAccessException("Entity [" + nature.entityClass().getSimpleName()
					+ "] does not participate in the current single-table query; aggregate fields must belong to the query entity. Use leftJoin for multi-table queries");
		}
		EntityMeta entityMeta = dao.getEntityMeta(getEntityClass());
		String columnName = entityMeta.getColumnName(nature.fieldName());
		if (columnName == null) {
			throw new DataAccessException("Property [" + nature.fieldName() + "] of entity ["
					+ getEntityClass().getSimpleName()
					+ "] is not a mapped database column (@Column); lambda conditions only accept mapped properties");
		}
		StringBuilder sql = new StringBuilder("SELECT ").append(column.getFunction().getSqlSegment(columnName))
				.append(" FROM ").append(entityMeta.getSchemaTable(null, null));
		String whereSql = getWhereSql();
		if (StringUtil.isNotBlank(whereSql)) {
			sql.append(" WHERE ").append(whereSql);
		}
		String lastSql = getLastSql();
		if (StringUtil.isNotBlank(lastSql)) {
			sql.append(" ").append(lastSql);
		}
		return dao.query().dataSource(getDataSource()).sql(sql.toString())
				.entity((Serializable) new IgnoreKeyCaseMap(getParams())).getValue(resultType);
	}

	/**
	 * 从属性引用推断Java类型;无法推断时使用Object.class
	 */
	private Class<?> propertyType(LambdaFn<T, ?> column) {
		try {
			FieldNature nature = LambdaUtils.extractNature(column);
			PropertyDescriptor descriptor = new PropertyDescriptor(nature.fieldName(), nature.entityClass());
			Class<?> type = descriptor.getPropertyType();
			if (type == null || type == Object.class) {
				return Object.class;
			}
			if (type.isPrimitive()) {
				if (type == int.class) {
					return Integer.class;
				}
				if (type == long.class) {
					return Long.class;
				}
				if (type == short.class) {
					return Short.class;
				}
				if (type == byte.class) {
					return Byte.class;
				}
				if (type == float.class) {
					return Float.class;
				}
				if (type == double.class) {
					return Double.class;
				}
				if (type == boolean.class) {
					return Boolean.class;
				}
				if (type == char.class) {
					return Character.class;
				}
			}
			return type;
		} catch (IntrospectionException | RuntimeException e) {
			return Object.class;
		}
	}

	/**
	 * @param page 分页对象
	 * @return 分页查询结果
	 */
	public Page<T> findPage(Page<?> page) {
		if (page == null) {
			throw new DataAccessException("Lambda findPage page must not be null");
		}
		prepareExecution();
		if (isJoinMode()) {
			// join分页走findPageByQuery(QueryExecutor):QueryExecutor可同时携带dataSource与pageOptimize
			// (link Query构建器无pageOptimize);pageOptimize为null时回退全局SqlToyConfig配置,行为与未设置一致
			QueryExecutor queryExecutor = new QueryExecutor(getSql(), getParams()).resultType(getEntityClass())
					.dataSource(getDataSource()).pageOptimize(pageOptimize).countSql(countSql);
			if (!translates.isEmpty()) {
				validateJoinTranslates();
				queryExecutor.translates(cloneTranslates());
			}
			return (Page<T>) dao.findPageByQuery(page, queryExecutor).getPageResult();
		}
		if (countSql != null) {
			throw new DataAccessException(
					"countSql is only supported by the join/SQL channel; the single-table channel uses EntityQuery's entity count and cannot accept a custom count sql");
		}
		return dao.findPageEntity(page, getEntityClass(), LambdaConvert.toEntityQuery(this));
	}

	/**
	 * @description 取前topSize条记录:topSize大于1取整数条,小于1按比例取(如0.2取20%);
	 *              单表与join通道均支持,排序由orderBy决定
	 * @param topSize 记录条数或比例(必须大于0)
	 * @return 结果集
	 */
	public List<T> findTop(double topSize) {
		if (topSize <= 0) {
			throw new DataAccessException("Lambda findTop topSize must be greater than 0");
		}
		prepareExecution();
		if (isJoinMode()) {
			return (List<T>) joinQuery(true).findTop(topSize);
		}
		return dao.findEntity(getEntityClass(), LambdaConvert.toEntityQuery(this).top(topSize));
	}

	/**
	 * @description 随机取randomSize条记录:randomSize大于1取整数条,小于1按比例取(如0.2取20%)
	 * @param randomSize 记录条数或比例(必须大于0)
	 * @return 结果集
	 */
	public List<T> findRandom(double randomSize) {
		if (randomSize <= 0) {
			throw new DataAccessException("Lambda findRandom randomSize must be greater than 0");
		}
		prepareExecution();
		if (isJoinMode()) {
			return (List<T>) joinQuery(true).findRandom(randomSize);
		}
		return dao.findEntity(getEntityClass(), LambdaConvert.toEntityQuery(this).random(randomSize));
	}

	/**
	 * @return 符合条件的记录数
	 */
	public long count() {
		prepareExecution();
		if (isJoinMode()) {
			// count不携带缓存翻译:count SQL不产出翻译列,附加translate只会增加配置合并开销
			return joinQuery(false).count();
		}
		// update 2026-11-22 单表通道count同样不携带翻译(与join通道口径一致):此前translates被
		// 透传到EntityQuery,count的执行链仍走翻译处理(补列+按DISTINCT包裹),既增加配置克隆开销,
		// 也会在distinct场景改变count口径
		return dao.getCount(getEntityClass(), LambdaConvert.toEntityQuery(this, false));
	}

	/**
	 * @description 构建join通道的查询执行器:走sqltoy既有的query()链式构建器(原生sql+命名参数+结果类型),
	 *              并经dataSource(ds)透传显式数据源(null时回退dao默认数据源,行为与未指定完全一致);
	 *              query()构建器内部即new
	 *              QueryExecutor(sql,params).resultType(..),与既有find(sql,map,resultType)同源,
	 *              故无需给LightDao新增任何方法即可支持find/findPage/findTop/findRandom/count全终端的数据源路由
	 * @param withTranslate 是否携带编程式缓存翻译(count场景传false)
	 */
	private Query joinQuery(boolean withTranslate) {
		Query query = dao.query().dataSource(getDataSource()).sql(getSql())
				.entity((Serializable) new IgnoreKeyCaseMap(getParams())).resultType(getEntityClass());
		if (withTranslate && !translates.isEmpty()) {
			validateJoinTranslates();
			query.translates(cloneTranslates());
		}
		return query;
	}

	/**
	 * @return 是否存在符合条件的记录
	 */
	public boolean exists() {
		// top-1命中即停,避免count全量聚合
		return !findTop(1).isEmpty();
	}

	private void requireDao() {
		if (dao == null) {
			throw new DataAccessException(
					"LambdaQuery is not bound to a dao; create it via lightDao.lambdaQuery(entityClass) or bind a dao with bind(dao) before executing");
		}
	}

	/**
	 * update 2026-11-22 执行前置:绑定校验+装配+组合/翻译组合校验。终端方法统一走此处,使
	 * "先组合(union/with/fromFast)再设置翻译"这类声明期校验覆盖不到的时序差异,也能在执行期被拦截
	 */
	private void prepareExecution() {
		requireDao();
		assemble(dao::getEntityMeta);
		validateTranslateComposition();
	}

	/**
	 * update 2026-11-22 翻译与组合的合法性校验(执行期):
	 * <li>组合分支(union/CTE/@fast内层)不得携带缓存翻译:它们只贡献SQL,翻译只在外层最终结果集
	 * 执行一次,声明期之后补设的翻译会被静默丢弃,故此处补齐执行期校验</li>
	 * <li>单表通道的"补列式"翻译(同列翻译为原地替换、不补列,不受影响)与 distinct/groupBy 冲突: 追加的查询列会改变 DISTINCT
	 * 的行口径,或在 groupBy 下成为非分组列</li>
	 */
	private void validateTranslateComposition() {
		Set<LambdaQuery<?>> visited = new HashSet<>();
		for (CteDef cte : ctes) {
			checkBranchTranslates(cte.query, "CTE [" + cte.name + "]", visited);
		}
		for (Object[] union : unions) {
			checkBranchTranslates((LambdaQuery<?>) union[1], "union branch", visited);
		}
		checkBranchTranslates(fastInner, "@fast inner query", visited);
		if (!isJoinMode() && !translates.isEmpty() && (distinct || StringUtil.isNotBlank(getGroupByColumns()))) {
			for (Translate translate : translates) {
				TranslateExtend extend = translate.getExtend();
				// update 2026-11-22 补列判定须含"同列翻译但目标未在投影中":findEntityBase的anti-no-op修复
				// 会对未投影的同列翻译补"key as column"查询列,同样改变DISTINCT身份/groupBy列表(此前仅按
				// key!=column判定漏掉该路径,select(id).distinct().translate(c,status)静默改变DISTINCT,审计实证)
				boolean appendsColumn = (StringUtil.isNotBlank(extend.keyColumn)
						&& !sameTranslateColumn(extend.keyColumn, extend.column))
						|| (!selectFields.isEmpty() && !isProjectedField(extend.column));
				if (appendsColumn) {
					throw new DataAccessException("Lambda cache translate with key [" + extend.keyColumn + "] -> ["
							+ extend.column + "] appends an extra query column and cannot be combined with "
							+ (distinct ? "distinct()" : "groupBy()")
							+ ": it changes the DISTINCT row identity / is not part of the group by list; "
							+ "use in-place translate(cacheName,column) on a selected column instead");
				}
			}
		}
	}

	/**
	 * update 2026-11-22 递归校验组合分支及其嵌套组合不得携带缓存翻译
	 */
	private static void checkBranchTranslates(LambdaQuery<?> branch, String label, Set<LambdaQuery<?>> visited) {
		if (branch == null || !visited.add(branch)) {
			return;
		}
		if (!branch.translates.isEmpty()) {
			throw new DataAccessException("Lambda " + label
					+ " cannot define cache translate (translate set after composition is also rejected); set translates on the root query, they are applied once on the final result set");
		}
		for (CteDef cte : branch.ctes) {
			checkBranchTranslates(cte.query, "CTE [" + cte.name + "]", visited);
		}
		for (Object[] union : branch.unions) {
			checkBranchTranslates((LambdaQuery<?>) union[1], "union branch", visited);
		}
		checkBranchTranslates(branch.fastInner, "@fast inner query", visited);
	}

	/**
	 * @description join关联步骤,on()完成后返回查询构建器继续添加条件或叠加join
	 */
	public final class JoinOn {

		private JoinOn(SqlKeyword joinKeyword, Class<?> entityClass) {
			joinContext.registerJoin(joinKeyword, entityClass);
		}

		/**
		 * @description 登记on等值关联字段对,完成后返回查询构建器
		 * @param columnA 关联字段A
		 * @param columnB 关联字段B
		 * @return 查询构建器
		 */
		public <A, B> LambdaQuery<T> on(LambdaFn<A, ?> columnA, LambdaFn<B, ?> columnB) {
			joinContext.registerOn(columnA, columnB);
			return LambdaQuery.this;
		}

		/**
		 * @description 登记同一join的两个on等值关联字段对(自动AND),完成后返回查询构建器
		 */
		public <A, B, C, D> LambdaQuery<T> on(LambdaFn<A, ?> columnA1, LambdaFn<B, ?> columnB1, LambdaFn<C, ?> columnA2,
				LambdaFn<D, ?> columnB2) {
			joinContext.registerOn(columnA1, columnB1, columnA2, columnB2);
			return LambdaQuery.this;
		}
	}
}