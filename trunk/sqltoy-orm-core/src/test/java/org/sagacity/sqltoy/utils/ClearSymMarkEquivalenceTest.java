package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.Random;

import org.junit.jupiter.api.Test;

/**
 * clearSymMarkContent 单遍实现与旧"删除后重扫"实现的差分回归。
 * <p>
 * 两侧都调用当前 getSymMarkIndex,隔离本次性能改写本身的行为差异;
 * 覆盖引号、括号与多字符 #[...] 标记,避免只验证单一标记形态。
 * </p>
 */
public class ClearSymMarkEquivalenceTest {

	private static String legacyClear(String sql, String startMark, String endMark) {
		if (sql == null) {
			return null;
		}
		StringBuilder lastSql = new StringBuilder(sql);
		int endMarkLength = endMark.length();
		int start = lastSql.indexOf(startMark);
		int symMarkEnd;
		while (start != -1) {
			symMarkEnd = StringUtil.getSymMarkIndex(startMark, endMark, lastSql.toString(), start);
			if (symMarkEnd != -1) {
				lastSql.delete(start, symMarkEnd + endMarkLength);
				start = lastSql.indexOf(startMark);
			} else {
				break;
			}
		}
		return lastSql.toString();
	}

	@Test
	public void crossBoundaryMarkerAfterDeletionMatchesLegacy() {
		String sql = "##[][x]";
		assertEquals(legacyClear(sql, "#[", "]"), StringUtil.clearSymMarkContent(sql, "#[", "]"),
				"删除后跨边界拼出的新标记须与旧实现一致");
	}

	@Test
	public void randomLongInputsMatchLegacy() {
		Random random = new Random(20261207L);
		char[] alphabet = "a#[]()'\"\\, ".toCharArray();
		String[][] markGroups = { { "'", "'" }, { "\"", "\"" }, { "(", ")" }, { "#[", "]" } };
		for (int round = 0; round < 200_000; round++) {
			int len = random.nextInt(61);
			StringBuilder input = new StringBuilder(len);
			for (int i = 0; i < len; i++) {
				input.append(alphabet[random.nextInt(alphabet.length)]);
			}
			String s = input.toString();
			for (String[] marks : markGroups) {
				assertEquals(legacyClear(s, marks[0], marks[1]),
						StringUtil.clearSymMarkContent(s, marks[0], marks[1]),
						"divergence marks=" + Arrays.toString(marks) + " src=" + s);
			}
		}
	}

	@Test
	public void arbitraryMultiCharMarkersMatchLegacy() {
		Random random = new Random(20261208L);
		char[] alphabet = "abcd/*[]<># ".toCharArray();
		String[][] markGroups = { { "ab", "cd" }, { "[[", "]]" }, { "/*", "*/" }, { "##", "##" },
				{ "<", ">" } };
		for (int round = 0; round < 100_000; round++) {
			int len = random.nextInt(51);
			StringBuilder input = new StringBuilder(len);
			for (int i = 0; i < len; i++) {
				input.append(alphabet[random.nextInt(alphabet.length)]);
			}
			String s = input.toString();
			for (String[] marks : markGroups) {
				assertEquals(legacyClear(s, marks[0], marks[1]),
						StringUtil.clearSymMarkContent(s, marks[0], marks[1]),
						"divergence marks=" + Arrays.toString(marks) + " src=" + s);
			}
		}
	}

	@Test
	public void exhaustiveCurrentImplEquivalence() {
		char[] alphabet = { 'a', ',', '"', '\'', '\\', '(', ')', '[', ']', '#' };
		int maxLen = 5;
		int total = 0;
		for (int len = 0; len <= maxLen; len++) {
			int combos = (int) Math.pow(alphabet.length, len);
			for (int code = 0; code < combos; code++) {
				char[] chars = new char[len];
				int v = code;
				for (int i = 0; i < len; i++) {
					chars[i] = alphabet[v % alphabet.length];
					v /= alphabet.length;
				}
				String s = new String(chars);
				total++;
				for (String[] marks : new String[][] { { "'", "'" }, { "\"", "\"" }, { "(", ")" }, { "#[", "]" } }) {
					assertEquals(legacyClear(s, marks[0], marks[1]),
							StringUtil.clearSymMarkContent(s, marks[0], marks[1]),
							"divergence marks=" + Arrays.toString(marks) + " src=" + s);
				}
			}
		}
		System.err.println("[clearSymMark-equivalence] total=" + total);
	}
}
