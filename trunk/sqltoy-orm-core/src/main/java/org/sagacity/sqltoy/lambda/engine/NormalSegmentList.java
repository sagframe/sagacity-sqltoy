package org.sagacity.sqltoy.lambda.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * @description where条件片段列表:相邻条件自动补AND连接符,合并重复连接符,剔除首尾悬挂连接符;源自MyBatis-Plus的NormalSegmentList(Apache-2.0)经sqltoy-plus移植,本次重构改写
 * @author zhongxuchen
 */
public class NormalSegmentList extends SegmentList {

	@Override
	public void addAll(List<SqlSegment> sqlSegments) {
		if (sqlSegments == null || sqlSegments.isEmpty()) {
			return;
		}
		// 自动追加and
		autoAddAnd(sqlSegments);
		for (SqlSegment sqlSegment : sqlSegments) {
			add(sqlSegment);
		}
	}

	@Override
	public void merge() {
		mergeSegments(segments);
	}

	/**
	 * update 2026-12-28 在副本上规整渲染,不破坏原始segments:构建器支持"渲染后继续追加条件"(复用),
	 * 此前getSqlSegment经merge()永久剔除尾部挂起的显式OR,中间渲染(如find()/getSql())后再追加条件
	 * 会被autoAddAnd补成AND,静默把用户的OR意图改成AND;副本渲染保留挂起连接符,下次追加仍按OR衔接,
	 * 最终渲染再剔除悬挂连接符,单次构建的最终SQL不变
	 */
	@Override
	public String getSqlSegment() {
		if (segments.isEmpty()) {
			return "";
		}
		List<SqlSegment> copy = new ArrayList<>(segments);
		mergeSegments(copy);
		return copy.stream().filter(Objects::nonNull).map(SqlSegment::getSqlSegment).collect(Collectors.joining(" "))
				+ " ";
	}

	private static void mergeSegments(List<SqlSegment> target) {
		// 合并相邻的and/or连接符,保留最后一个
		List<Integer> deleteIndexes = new ArrayList<>();
		for (int i = 0; i < target.size() - 1; i++) {
			if (MatchSegment.AND_OR.match(target.get(i)) && MatchSegment.AND_OR.match(target.get(i + 1))) {
				deleteIndexes.add(i);
			}
		}
		if (!deleteIndexes.isEmpty()) {
			List<SqlSegment> remain = new ArrayList<>();
			for (int i = 0; i < target.size(); i++) {
				if (!deleteIndexes.contains(i)) {
					remain.add(target.get(i));
				}
			}
			target.clear();
			target.addAll(remain);
		}
		// 剔除首尾多余的and/or连接符;尾部悬挂NOT(空not()留下)剔除,首部NOT合法(NOT (...) AND x)保留;
		// 循环至稳定:剔除NOT后可能暴露新的尾部连接符
		boolean changed = true;
		while (changed) {
			changed = filterFirst(target, MatchSegment.AND_OR::match);
			changed |= filterLast(target,
					segment -> MatchSegment.AND_OR.match(segment) || MatchSegment.NOT.match(segment));
		}
	}

	private void autoAddAnd(List<SqlSegment> sqlSegments) {
		if (segments.isEmpty()) {
			return;
		}
		SqlSegment firstSegment = sqlSegments.get(0);
		SqlSegment lastSegment = segments.get(segments.size() - 1);
		// and()/or()开头不补;末尾是连接符或NOT时不补
		if (MatchSegment.AND_OR.match(firstSegment)) {
			return;
		}
		boolean lastIsConnector = MatchSegment.AND_OR.match(lastSegment) || MatchSegment.NOT.match(lastSegment);
		if (lastIsConnector) {
			return;
		}
		// NOT开头批次:前面已有普通条件时补AND(a NOT (b)非法,应为a AND NOT (b));列表首位置不补
		add(SqlKeyword.AND);
	}

	/**
	 * @description 空分组装配后取消紧随其前的显式OR连接符(prefix延后拼接的补偿):启用但无谓词的OR分支
	 *              若保留,会被后续条件当作OR左连接符而扩大结果范围
	 */
	public void removeTrailingOr() {
		if (!segments.isEmpty() && segments.get(segments.size() - 1) == SqlKeyword.OR) {
			segments.remove(segments.size() - 1);
		}
	}

	/**
	 * @description 剔除首个满足条件的片段
	 */
	private static boolean filterFirst(List<SqlSegment> target, Predicate<SqlSegment> predicate) {
		if (!target.isEmpty() && predicate.test(target.get(0))) {
			target.remove(0);
			return true;
		}
		return false;
	}

	/**
	 * @description 剔除末尾满足条件的片段
	 */
	private static boolean filterLast(List<SqlSegment> target, Predicate<SqlSegment> predicate) {
		if (!target.isEmpty() && predicate.test(target.get(target.size() - 1))) {
			target.remove(target.size() - 1);
			return true;
		}
		return false;
	}
}
