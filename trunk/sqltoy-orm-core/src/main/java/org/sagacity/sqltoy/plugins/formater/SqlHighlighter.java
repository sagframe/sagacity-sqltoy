package org.sagacity.sqltoy.plugins.formater;

/**
 * @project sagacity-sqltoy
 * @description debug SQL 语法高亮(控制台/日志 ANSI 等)
 * @author 李小平
 * @version v1.0,Date:2026-12-04
 */
public interface SqlHighlighter {

	/**
	 * 按方言对 SQL 做语法高亮
	 * 
	 * @param sql     已拟合参数、可选格式化后的 SQL
	 * @param dialect 数据方言(如 mysql、oracle、postgresql)
	 * @return 高亮后的文本;无需处理时返回原文
	 */
	default String highlight(String sql, String dialect) {
		return sql;
	}
}
