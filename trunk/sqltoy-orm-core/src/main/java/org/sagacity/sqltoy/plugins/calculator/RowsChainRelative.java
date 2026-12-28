package org.sagacity.sqltoy.plugins.calculator;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

import org.sagacity.sqltoy.config.model.LabelIndexModel;
import org.sagacity.sqltoy.config.model.RowsChainRelativeModel;
import org.sagacity.sqltoy.utils.CollectionUtil;
import org.sagacity.sqltoy.utils.NumberUtil;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 对集合数据以行与行之间的比较(环比计算)
 * @author zhongxuchen
 * @version v1.0,Date:2020-03-25
 * @modify Date:2024-08-30 divedData.equals(BigDecimal.ZERO) 存在bug
 */
@SuppressWarnings({ "rawtypes", "unchecked" })
public class RowsChainRelative {
	private final static Logger logger = LoggerFactory.getLogger(RowsChainRelative.class);

	// |月份 | 产品 |交易笔数 | 环比 | 金额 | 环比 | 收入 | 环比 |
	// | 5月 | 香蕉 | 2000 | 环比 | 金额 | 环比 | 收入 | 环比 |
	// | 5月 | 苹果 | 2000 | 环比 | 金额 | 环比 | 收入 | 环比 |
	// | 4月 | 香蕉 | 2000 | 环比 | 金额 | 环比 | 收入 | 环比 |0
	// | 4月 | 苹果 | 2000 | 环比 | 金额 | 环比 | 收入 | 环比 |1
	// | 3月 | 香蕉 | 2000 | 环比 | 金额 | 环比 | 收入 | 环比 |
	// | 3月 | 苹果 | 2000 | 环比 | 金额 | 环比 | 收入 | 环比 |
	/**
	 * <rows-chain-relative group-column="产品" relative-index="0,1"
	 */
	public static void process(RowsChainRelativeModel rowsRelative, LabelIndexModel labelIndexMap, List result) {
		if (result == null || result.size() < 2) {
			return;
		}
		if (rowsRelative.getRelativeColumns() == null || rowsRelative.getRelativeColumns().length == 0) {
			throw new IllegalArgumentException(
					"rows-chain-relative calculation does not specify the relative-columns for the chain comparison, please check!");
		}
		int dataSize = result.size();
		// 5,3-2+0+1
		boolean isAppend = rowsRelative.isInsert();
		// 实际需要计算的列(如果环比值是插入模式,则需要调整列的对应index)
		Integer[] realRelativeCols = new Integer[rowsRelative.getRelativeColumns().length];
		int start = rowsRelative.getStartRow() == null ? 0 : rowsRelative.getStartRow();
		// update 2026-11-24 负数startRow钳到0,避免按负下标取行越界
		if (start < 0) {
			start = 0;
		}
		int end = rowsRelative.getEndRow() == null ? dataSize - 1 : rowsRelative.getEndRow();
		// update 2026-11-24
		// 负数endRow按python式从末尾计:dataSize+end(-1指最后一行);原dataSize-1+end会差1
		if (end < 0) {
			end = dataSize + end;
		}
		if (end > dataSize - 1) {
			end = dataSize - 1;
		}
		int groupSize = 1;
		// 通过分组列来提取分组对比的数据长度(如不同品类不同月份的对比,品类数量即为groupSize)
		// 如单品类则groupSize为1
		if (StringUtil.isNotBlank(rowsRelative.getGroupColumn())) {
			int groupColIndex;
			if (NumberUtil.isInteger(rowsRelative.getGroupColumn())) {
				groupColIndex = Integer.parseInt(rowsRelative.getGroupColumn());
			} else {
				groupColIndex = labelIndexMap.get(rowsRelative.getGroupColumn().toLowerCase(Locale.ROOT));
			}
			if (groupColIndex >= 0 && groupColIndex < ((List) result.get(0)).size()) {
				HashSet map = new HashSet();
				List rowData;
				for (int i = start; i <= end; i++) {
					rowData = (List) result.get(i);
					map.add(rowData.get(groupColIndex));
				}
				groupSize = map.size();
			}
		}
		// update 2026-11-24
		// 起止行之间没有数据时(如start-row比end-row大1、负数end-row恰好超出末尾1行、start-row超出最后一行)，
		// 上面提取不到任何分组值，groupSize为0会让下面两个循环的步长变成0从而死循环
		// (原边界i>start/i<end这种情况下不会进入循环)，这里钳到1，与ColsChainRelative的处理一致
		if (groupSize < 1) {
			groupSize = 1;
		}
		Integer[] relativeIndexs = rowsRelative.getRelativeIndexs();
		if (relativeIndexs == null || relativeIndexs.length == 0) {
			relativeIndexs = new Integer[groupSize];
			for (int i = 0; i < groupSize; i++) {
				relativeIndexs[i] = i;
			}
		} else {
			// 从低到高排列
			CollectionUtil.sortArray(relativeIndexs, false);
		}
		// update 2026-11-24 relative-index超出分组长度[0,groupSize)时对应行会被跳过(表现为少算值),
		// 属配置错误,一次性告警使其可见(不改变跳过行为)
		for (int idx : relativeIndexs) {
			if (idx < 0 || idx >= groupSize) {
				logger.warn(
						"rows-chain-relative relative-index [{}] is out of group-size [0,{}), the corresponding rows will be skipped, please check the relative-indexs configuration!",
						idx, groupSize);
				break;
			}
		}
		int addIndex = 0;
		String relativeCol;
		for (int i = 0; i < rowsRelative.getRelativeColumns().length; i++) {
			relativeCol = rowsRelative.getRelativeColumns()[i].toLowerCase(Locale.ROOT);
			if (NumberUtil.isInteger(relativeCol)) {
				realRelativeCols[i] = Integer.parseInt(relativeCol) + addIndex;
			} else {
				realRelativeCols[i] = labelIndexMap.get(relativeCol) + addIndex;
			}
			if (isAppend) {
				addIndex++;
			}
		}
		String defaultValue = rowsRelative.getDefaultValue();
		// 如果是插入，直接先将集合数据环比列补充上去，从而实现所有环比计算都是update
		if (isAppend) {
			List rowList;
			for (int i = 0, n = result.size(); i < n; i++) {
				rowList = (List) result.get(i);
				for (int j = 0; j < realRelativeCols.length; j++) {
					rowList.add(realRelativeCols[j] + 1, defaultValue);
				}
			}
		}

		BigDecimal divData = BigDecimal.ZERO;
		BigDecimal divedData = BigDecimal.ZERO;
		int radixSize = rowsRelative.getRadixSize();
		boolean isIncrement = rowsRelative.isReduceOne();
		BigDecimal multiply = BigDecimal.valueOf(rowsRelative.getMultiply());
		RoundingMode roundingMode = (rowsRelative.getRoundingMode() == null) ? RoundingMode.HALF_UP
				: rowsRelative.getRoundingMode();
		// 由下往上排序(第一组数据无需计算)
		int index;
		int colIndex;
		String format = rowsRelative.getFormat();
		BigDecimal value;
		int divIndex;
		int divedIndex;
		List divRowList;
		List divedRowList;
		boolean divIsZero;
		// 逆序(从下到上)
		if (rowsRelative.isReverse()) {
			// update 2026-11-24 下界含首组:i>=start+groupSize-1;原i>start在groupSize=1时漏掉首行。
			// groupSize=2时与旧界完全等价;groupSize>=3时新界更严格(要求首块完整落在区间内),
			// 首块不完整时旧界会取到start之前的行并抛数组越界
			for (int i = end - groupSize; i >= start + groupSize - 1; i = i - groupSize) {
				for (int j = 0; j < relativeIndexs.length; j++) {
					index = relativeIndexs[j];
					divIndex = i - groupSize + index + 1;
					divedIndex = i + index + 1;
					// update 2026-11-24 relative-index超出分组长度时取到的行会落在起止行之外(原先数组越界)，跳过
					if (divIndex < start || divIndex > end || divedIndex < start || divedIndex > end) {
						continue;
					}
					divRowList = (List) result.get(divIndex);
					divedRowList = (List) result.get(divedIndex);
					// 对环比列进行数据运算(环比结果列必须是在比较值列的后面第一列)
					for (int k = 0; k < realRelativeCols.length; k++) {
						colIndex = realRelativeCols[k];
						divData = BigDecimal.ZERO;
						divedData = BigDecimal.ZERO;
						if (divRowList.get(colIndex) != null) {
							divData = new BigDecimal(divRowList.get(colIndex).toString());
						}
						if (divedRowList.get(colIndex) != null) {
							divedData = new BigDecimal(divedRowList.get(colIndex).toString());
						}
						if (divedData.compareTo(BigDecimal.ZERO) == 0) {
							divIsZero = divData.compareTo(BigDecimal.ZERO) == 0;
							if (format == null) {
								divRowList.set(colIndex + 1, divIsZero ? BigDecimal.ZERO : defaultValue);
							} else {
								divRowList.set(colIndex + 1,
										divIsZero ? NumberUtil.format(BigDecimal.ZERO, format) : defaultValue);
							}
						} else {
							if (isIncrement) {
								value = divData.subtract(divedData).multiply(multiply).divide(divedData, radixSize,
										roundingMode);
							} else {
								value = divData.multiply(multiply).divide(divedData, radixSize, roundingMode);
							}
							if (format == null) {
								divRowList.set(colIndex + 1, value);
							} else {
								divRowList.set(colIndex + 1, NumberUtil.format(value, format));
							}
						}
					}
				}
			}
		} else {
			// update 2026-11-24 上界含末组:i<=end-groupSize+1;原i<end在groupSize=1时漏掉末行。
			// groupSize=2时与旧界完全等价;groupSize>=3时新界更严格(要求末块完整落在区间内),
			// 末块不完整时旧界会取到end之后的行并抛数组越界
			for (int i = start + groupSize; i <= end - groupSize + 1; i = i + groupSize) {
				for (int j = 0; j < relativeIndexs.length; j++) {
					index = relativeIndexs[j];
					divIndex = i + index;
					divedIndex = i + index - groupSize;
					// update 2026-11-24 relative-index超出分组长度时取到的行会落在起止行之外(原先数组越界)，跳过
					if (divIndex < start || divIndex > end || divedIndex < start || divedIndex > end) {
						continue;
					}
					divRowList = (List) result.get(divIndex);
					divedRowList = (List) result.get(divedIndex);
					// 对环比列进行数据运算(环比结果列必须是在比较值列的后面第一列)
					for (int k = 0; k < realRelativeCols.length; k++) {
						colIndex = realRelativeCols[k];
						divData = BigDecimal.ZERO;
						divedData = BigDecimal.ZERO;
						if (divRowList.get(colIndex) != null) {
							divData = new BigDecimal(divRowList.get(colIndex).toString());
						}
						if (divedRowList.get(colIndex) != null) {
							divedData = new BigDecimal(divedRowList.get(colIndex).toString());
						}
						// update 2024-08-30
						// divedData.equals(BigDecimal.ZERO)存在bug,改用compareTo(BigDecimal.ZERO)判断
						if (divedData.compareTo(BigDecimal.ZERO) == 0) {
							divIsZero = divData.compareTo(BigDecimal.ZERO) == 0;
							if (format == null) {
								divRowList.set(colIndex + 1, divIsZero ? BigDecimal.ZERO : defaultValue);
							} else {
								divRowList.set(colIndex + 1,
										divIsZero ? NumberUtil.format(BigDecimal.ZERO, format) : defaultValue);
							}
						} else {
							if (isIncrement) {
								value = divData.subtract(divedData).multiply(multiply).divide(divedData, radixSize,
										roundingMode);
							} else {
								value = divData.multiply(multiply).divide(divedData, radixSize, roundingMode);
							}
							if (format == null) {
								divRowList.set(colIndex + 1, value);
							} else {
								divRowList.set(colIndex + 1, NumberUtil.format(value, format));
							}
						}
					}
				}
			}
		}
	}
}