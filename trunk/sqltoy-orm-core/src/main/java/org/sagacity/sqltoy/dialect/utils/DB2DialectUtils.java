package org.sagacity.sqltoy.dialect.utils;

import org.sagacity.sqltoy.config.model.FieldMeta;
import org.sagacity.sqltoy.config.model.PKStrategy;
import org.sagacity.sqltoy.model.JdbcTypes;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.NativeTypeUtils;
import org.sagacity.sqltoy.utils.StringUtil;

/**
 * @project sagacity-sqltoy
 * @description 提供db2数据库通用的操作功能实现,为不同版本提供支持
 * @author zhongxuchen
 * @version v1.0,Date:2015-02-28
 */
public class DB2DialectUtils {

	// 新的驱动级别无需转换(目前保留2023-06-09)
	/**
	 * 组织merge into 语句中select 的字段，进行类型转换
	 * 
	 * @param sql
	 * @param columnName
	 * @param fieldMeta
	 */
	public static void wrapSelectFields(StringBuilder sql, String columnName, FieldMeta fieldMeta) {
		int jdbcType = fieldMeta.getType();
		int length = fieldMeta.getLength();
		// update 2026-11-21 特殊族nativeType跨方言翻译前置:quickvo按源库生成(如pg的jsonb列生成
		// String字段+nativeType=jsonb),按jdbcType分支裸?或原样cast在目标方言产生类型错配
		// (实测pg上COALESCE(varchar,jsonb)报错);族可翻译按目标cast,数组族null回落原链
		// (h2进组件链),族不可识别(null)保持原链nativeType精确控制
		String specialCast = (fieldMeta.getSpecialFamily() == null) ? null
				: NativeTypeUtils.specialCastType(DataSourceUtils.DBType.DB2, fieldMeta.getSpecialFamily(),
						fieldMeta.getNativeType());
		if (StringUtil.isNotBlank(specialCast)) {
			sql.append("cast(? as " + specialCast + ")");
		} else if (NativeTypeUtils.isTextLob(fieldMeta.getNativeType(), jdbcType)) {
			// update 2026-12-23
			// 文本LOB(尤其jdbcType=OTHER+nativeType=LONGTEXT/TEXT)与CLOB同族裸?绑定,
			// 与DDL→CLOB同口径;否则落else原样cast(? as LONGTEXT/TEXT)报SQLCODE=-204
			sql.append("?");
		} else if (jdbcType == java.sql.Types.VARCHAR || jdbcType == java.sql.Types.NVARCHAR
				|| jdbcType == java.sql.Types.LONGVARCHAR || jdbcType == java.sql.Types.LONGNVARCHAR) {
			sql.append("?");
		} else if (jdbcType == java.sql.Types.CHAR || jdbcType == java.sql.Types.NCHAR) {
			sql.append("?");
		} else if (jdbcType == java.sql.Types.DATE) {
			sql.append("cast(? as DATE)");
		} else if (jdbcType == java.sql.Types.NUMERIC || jdbcType == java.sql.Types.DECIMAL) {
			// update 2026-9-14 裸cast(? as
			// DECIMAL)在db2默认DECIMAL(5,0),小数部分被截断(saveOrUpdateAll真库实测88.88截为88致更新值失真);
			// 精度/标度已知按列定义cast(quickvo形态),未知时用大标度兜底(db2最大precision=31)
			if (fieldMeta.getPrecision() > 0) {
				sql.append("cast(? as DECIMAL(" + fieldMeta.getPrecision() + "," + fieldMeta.getScale() + "))");
			} else {
				sql.append("cast(? as DECIMAL(31,6))");
			}
		} else if (jdbcType == java.sql.Types.BIGINT) {
			sql.append("cast(? as BIGINT)");
		} else if (jdbcType == java.sql.Types.INTEGER || jdbcType == java.sql.Types.TINYINT
				|| jdbcType == java.sql.Types.SMALLINT) {
			sql.append("cast(? as INTEGER)");
		} else if (jdbcType == java.sql.Types.TIMESTAMP) {
			sql.append("cast(? as TIMESTAMP)");
		} else if (jdbcType == JdbcTypes.UUID) {
			// update 2026-11-22 uuid列jdbcType分派(族parse期上调可达):pg内核系/h2原生列
			// cast定型;其余方言uuid为varchar(36)承载列裸?即正确(else的nativeType原样cast
			// 在dm/db2等目标非法,须在此拦截)
			sql.append("?");
		} else if (jdbcType == java.sql.Types.TIMESTAMP_WITH_TIMEZONE) {
			// update 2026-11-22 2014此前落else以nativeType原样cast(? as timestamptz),db2非法,
			// db2 TIMESTAMP无时区语义(DDL同降级),绑定时区由驱动处理
			sql.append("cast(? as TIMESTAMP)");
		} else if (jdbcType == java.sql.Types.DOUBLE) {
			sql.append("cast(? as DOUBLE)");
		} else if (jdbcType == java.sql.Types.FLOAT) {
			sql.append("cast(? as DOUBLE)");
		} else if (jdbcType == java.sql.Types.REAL) {
			sql.append("cast(? as REAL)");
		} else if (jdbcType == java.sql.Types.TIME) {
			sql.append("cast(? as TIME)");
		} else if (jdbcType == java.sql.Types.BOOLEAN) {
			sql.append("cast(? as BOOLEAN)");
		} else if (jdbcType == java.sql.Types.BINARY && !NativeTypeUtils.isBinaryLob(fieldMeta.getNativeType(), null)) {
			sql.append("cast(? as BINARY LARGE OBJECT(" + length + "))");
		} else if (jdbcType == java.sql.Types.BLOB || NativeTypeUtils.isBinaryLob(fieldMeta.getNativeType(), null)) {
			// update 2026-12-23 二进制LOB(nativeType
			// blob族,jdbcType常VARBINARY)与BLOB同族裸?绑定,与DDL→BLOB
			// 同口径;否则落else原样cast(? as LONGBLOB)报SQLCODE=-204(真库实证)。jdbcType=BINARY+
			// nativeType blob族须先命中本分支,否则cast BINARY LARGE OBJECT(0)报SQLCODE=-604
			sql.append("?");
		} else if (jdbcType == JdbcTypes.JSON || jdbcType == JdbcTypes.JSONB) {
			// update 2026-9-6 实测db2 11.5无JSON类型(cast as JSON报SQLCODE=-204
			// JSON未定义),JSON以字符列承载直接绑定参数(db2 12的JSON列亦接受字符串隐式转换)
			sql.append("?");
		} else if (jdbcType == JdbcTypes.GEOMETRY) {
			// update 2026-9-10 实测db2(db2gse扩展,db2se
			// enable_db启用)的ST_Geometry列裸?+setString报类型错误,SQL层以
			// ST_GeomFromText(wkt,srid)包装,参数按VARCHAR绑定(含null实测通过);按GSE探测+nativeType分派
			// (12.1起内置引擎与GSE可并存,纯版本分派会在GSE列上误选内置函数报-408),详见DialectExtUtils.db2GeomFromTextWrap
			sql.append(DialectExtUtils.db2GeomFromTextWrap(fieldMeta));
		} else if (jdbcType == JdbcTypes.VECTOR) {
			// update 2026-9-10 db2 12.1.2+支持vector类型,与应用交互采用'[1,2,3]'字符串形式
			// 实测12.1.2.0/12.1.5.0双版本:cast(? as VECTOR)与cast(? as
			// VECTOR(n,FLOAT32))均报错(-20441/-461,
			// 参数标记不允许cast到VECTOR);裸?+setString全链路通过(update的nvl/coalesce、merge的using+matched
			// update
			// 及null保留语义、读回getObject为String文本),改用裸?
			sql.append("?");
		} else {
			// 数组、json等特殊类型
			// update 2026-11-21 到达此处族为null(如dm具名VARRAY/db2gse形态,原样透传精确控制)
			// 或数组族等前置翻译null场景(回落裸?)
			if (StringUtil.isNotBlank(fieldMeta.getNativeType()) && fieldMeta.getSpecialFamily() == null) {
				sql.append("cast(? as " + fieldMeta.getNativeType() + ")");
			} else {
				sql.append("?");
			}
		}
		sql.append(" as ");
		sql.append(columnName);
	}

	/**
	 * 主键策略是identity或sequence时，主键值允许不由数据库内部自动产生，可人工赋值
	 * 
	 * @param pkStrategy
	 * @return
	 */
	public static boolean allowAssignPKValue(PKStrategy pkStrategy) {
		if (pkStrategy == null) {
			return true;
		}
		if (pkStrategy.equals(PKStrategy.SEQUENCE)) {
			return true;
		}
		if (pkStrategy.equals(PKStrategy.IDENTITY)) {
			return false;
		}
		return true;
	}
}
