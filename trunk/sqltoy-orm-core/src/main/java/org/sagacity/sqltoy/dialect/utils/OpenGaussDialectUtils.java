package org.sagacity.sqltoy.dialect.utils;

import java.io.Serializable;
import java.sql.Connection;

import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.FieldMeta;
import org.sagacity.sqltoy.config.model.PKStrategy;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.JdbcTypes;
import org.sagacity.sqltoy.utils.BeanUtil;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.NativeTypeUtils;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;

/**
 * @author ming
 * @version v1.0,Date:2024-10-25
 * @project sagacity-sqltoy
 * @description 提供gaussdb数据库相关的特殊逻辑处理封装
 * @modify Date:2024-10-25, 修改说明
 */
public class OpenGaussDialectUtils {
	/**
	 * 主键策略是sequence时，主键值允许不由数据库内部自动产生，可人工赋值
	 * 
	 * @param pkStrategy
	 * @return
	 */
	public static boolean allowAssignPKValue(PKStrategy pkStrategy) {
		if (pkStrategy == null) {
			return true;
		}
		// sequence
		if (pkStrategy.equals(PKStrategy.SEQUENCE)) {
			return true;
		}
		// update 2026-9-6 openGauss(5.0/7.0)无generated as
		// identity列语法,建表用bigserial(隐式序列默认值),identity策略须省略主键列让默认值生效(实测insert省略id列时自动生成);
		// 原照搬PG10+返回true会显式含id列插null违反非空(此前openGauss identity被误判不可用)
		if (pkStrategy.equals(PKStrategy.IDENTITY)) {
			return false;
		}
		return true;
	}

	/**
	 * 组织获取gaussdb、mogdb类型数据库的save场景下的主键策略
	 * 
	 * @param entityMeta
	 * @param entity
	 * @param profile
	 * @param conn
	 * @return
	 */
	public static PKStrategy getSavePkStrategy(EntityMeta entityMeta, Serializable entity, DBProfile profile,
			Connection conn) {
		Integer dbType = profile.getDbType();
		PKStrategy pkStrategy = entityMeta.getIdStrategy();
		// gaussdb\mogdb\vastbase\opengauss 主键策略是sequence模式需要先获取主键值
		if (pkStrategy != null && pkStrategy.equals(PKStrategy.SEQUENCE)) {
			// 取实体对象的主键值
			Object id = BeanUtil.getProperty(entity, entityMeta.getIdArray()[0]);
			// 为null通过sequence获取
			if (StringUtil.isBlank(id)) {
				id = SqlUtil.getSequenceValue(conn, entityMeta.getSequence(), dbType);
				BeanUtil.setProperty(entity, entityMeta.getIdArray()[0], id);
			}
			pkStrategy = PKStrategy.ASSIGN;
		}
		return pkStrategy;
	}

	/**
	 * 组织merge into 语句中select 的字段，进行类型转换
	 * 
	 * @param sql
	 * @param columnName
	 * @param fieldMeta
	 * @param profile
	 */
	public static void wrapSelectFields(StringBuilder sql, String columnName, FieldMeta fieldMeta, DBProfile profile) {
		Integer dbType = profile.getDbType();
		int jdbcType = fieldMeta.getType();
		// update 2026-11-21 特殊族nativeType跨方言翻译前置(同pg工具,目标取当前dbType)
		int specialTarget = (dbType == null) ? DataSourceUtils.DBType.OPENGAUSS : dbType;
		String specialCast = (fieldMeta.getSpecialFamily() == null) ? null
				: NativeTypeUtils.specialCastType(specialTarget, fieldMeta.getSpecialFamily(),
						fieldMeta.getNativeType());
		if (StringUtil.isNotBlank(specialCast)) {
			sql.append("cast(? as " + specialCast + ")");
		} else if (NativeTypeUtils.isTextLob(fieldMeta.getNativeType(), jdbcType)) {
			// update 2026-12-23
			// 文本LOB(尤其jdbcType=OTHER+nativeType=LONGTEXT/TEXT)按DDL→TEXT同口径
			// 定型,避免落else原样cast(? as LONGTEXT)报type不存在
			sql.append("cast(? as text)");
		} else if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NVARCHAR
				|| jdbcType == java.sql.Types.LONGVARCHAR || jdbcType == java.sql.Types.LONGNVARCHAR) {
			sql.append("?");
		} else if (jdbcType == java.sql.Types.CHAR || jdbcType == java.sql.Types.NCHAR) {
			sql.append("?");
		} else if (jdbcType == java.sql.Types.DATE) {
			sql.append("cast(? as date)");
		} else if (jdbcType == java.sql.Types.NUMERIC) {
			sql.append("cast(? as numeric)");
		} else if (jdbcType == java.sql.Types.DECIMAL) {
			sql.append("cast(? as decimal)");
		} else if (jdbcType == java.sql.Types.BIGINT) {
			sql.append("cast(? as bigint)");
		} else if (jdbcType == java.sql.Types.INTEGER || jdbcType == java.sql.Types.TINYINT
				|| jdbcType == java.sql.Types.SMALLINT) {
			sql.append("cast(? as integer)");
		} else if (jdbcType == java.sql.Types.TIMESTAMP) {
			sql.append("cast(? as timestamp)");
		} else if (jdbcType == JdbcTypes.UUID) {
			// update 2026-11-22 uuid列jdbcType分派(族parse期上调可达):pg内核系/h2原生列
			// cast定型;其余方言uuid为varchar(36)承载列裸?即正确(else的nativeType原样cast
			// 在dm/db2等目标非法,须在此拦截)
			sql.append("cast(? as uuid)");
		} else if (jdbcType == java.sql.Types.TIMESTAMP_WITH_TIMEZONE) {
			// update 2026-11-22 2014此前落else以nativeType(timestamptz)原样cast,显式定型
			sql.append("cast(? as timestamptz)");
		} else if (jdbcType == java.sql.Types.DOUBLE) {
			sql.append("cast(? as double precision)");
		} else if (jdbcType == java.sql.Types.FLOAT) {
			sql.append("cast(? as double precision)");
		} else if (jdbcType == java.sql.Types.REAL) {
			sql.append("cast(? as real)");
		} else if (jdbcType == java.sql.Types.TIME) {
			sql.append("cast(? as time)");
		} else if (jdbcType == java.sql.Types.BOOLEAN) {
			sql.append("cast(? as boolean)");
		} else if (jdbcType == java.sql.Types.BINARY) {
			sql.append("cast(? as bytea)");
		} else if (jdbcType == java.sql.Types.BLOB || NativeTypeUtils.isBinaryLob(fieldMeta.getNativeType(), null)) {
			// update 2026-12-23 二进制LOB(nativeType
			// blob族,jdbcType常VARBINARY/LONGVARBINARY)与BLOB同族按bytea
			// 定型,与DDL→BYTEA同口径;否则落else原样cast(? as LONGBLOB)报type不存在(真库实证)
			sql.append("cast(? as bytea)");
		} else if (jdbcType == JdbcTypes.JSON || jdbcType == JdbcTypes.JSONB) {
			// update 2026-9-10
			// oscar排除cast:传统Oscar(com.oscar.Driver)无json类型(json数据以CLOB/VARCHAR列承载),
			// cast(? as json)必败,裸?+setString绑定为正确形态(驱动jar解包实证非og同源内核,详见DialectUtils同日注释)
			if (dbType != null && dbType == DBType.OSCAR) {
				sql.append("?");
			} else {
				sql.append((jdbcType == JdbcTypes.JSONB) ? "cast(? as jsonb)" : "cast(? as json)");
			}
		} else if (jdbcType == JdbcTypes.VECTOR) {
			// update 2026-9-10 oscar排除cast:传统Oscar无vector类型,cast必败,回归裸?+setString
			if (dbType != null && dbType == DBType.OSCAR) {
				sql.append("?");
			} else {
				// update 2026-9-10 gaussdb企业版向量类型名为floatvector,其余为vector;vastbase G100
				// 3.0实测向量类型名同为floatvector(无vector别名)
				// cast用于兜底setString等字符串参数场景,PGobject包装参数类型已正确
				sql.append("cast(? as ")
						.append(dbType != null && (dbType == DBType.GAUSSDB || dbType == DBType.VASTBASE)
								? "floatvector"
								: "vector")
						.append(")");
			}
		} else if (jdbcType == JdbcTypes.GEOMETRY) {
			// geometry类型参数通过PGobject包装后类型已正确,cast用于兜底setString等字符串参数场景
			sql.append("cast(? as geometry)");
		} else {
			// 数组、json等特殊类型
			// update 2026-11-21 到达此处族为null(原样透传精确控制)或前置翻译null场景,
			// 可翻译族已在前置分支处理(见方法头)
			if (StringUtil.isNotBlank(fieldMeta.getNativeType()) && fieldMeta.getSpecialFamily() == null) {
				sql.append("cast(? as " + fieldMeta.getNativeType() + ")");
			} else {
				// update 2026-11-21 数组列按组件类型cast定型(本else分支服务gaussdb/openGauss/mogdb/
				// vastbase/stardb/oscar),与PostgreSqlDialectUtils同优先链(nativeType>组件cast>裸?),
				// cast元素类型名与SqlUtil.setArray的createArrayOf口径对齐;未识别组件维持裸?
				// 走@Column(nativeType=..)口子;oscar数组能力未实证,cast与否不影响裸?现状语义
				String pgElementType = PostgreSqlDialectUtils.pgArrayElementTypeName(fieldMeta.getArrayComponentType());
				if (pgElementType != null) {
					sql.append("cast(? as " + pgElementType + "[])");
				} else {
					sql.append("?");
				}
			}
		}
		sql.append(" as ");
		sql.append(columnName);
	}
}
