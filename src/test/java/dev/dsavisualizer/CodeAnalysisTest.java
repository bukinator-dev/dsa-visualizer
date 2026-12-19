package dev.dsavisualizer;

import com.intellij.openapi.editor.Document;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.Set;

public class CodeAnalysisTest extends BasePlatformTestCase {

    private CodeAnalysis analyze(String fileName, String code, String caretAt) {
        PsiFile file = myFixture.configureByText(fileName, code);
        Document doc = PsiDocumentManager.getInstance(getProject()).getDocument(file);
        int offset = code.indexOf(caretAt);
        return CodeAnalysis.forDocument(getProject(), doc, offset, doc.getLineNumber(offset));
    }

    public void testPython() {
        String code = """
                class Solution:
                    def isPalindrome(self, s: str) -> bool:
                        left, right = 0, len(s) - 1  # left pointer
                        while left < right:
                            if s[left] != s[right - 1] or s[left] == '#':
                                return False
                            left += 1
                        return self.memo[mid]
                """;
        CodeAnalysis a = analyze("sol.py", code, "left += 1");
        assertEquals(Set.of("left", "right"), a.indexVars.get("s"));
        assertEquals(Set.of("mid"), a.indexVars.get("memo"));
        assertTrue(a.referenced.containsAll(Set.of("left", "right", "s", "memo")));
        assertFalse(a.referenced.contains("pointer")); // only in a comment
        assertEquals(1, a.anchorFor("s"));       // parameter: the def line
        assertEquals(2, a.anchorFor("left"));    // first assignment
    }

    public void testGo() {
        String code = """
                package main

                func search(nums []int, target int) int {
                    lo, hi := 0, len(nums)-1
                    for lo <= hi {
                        mid := lo + (hi-lo)/2 // middle
                        if nums[mid] == target {
                            return mid
                        }
                    }
                    var grid [3][3]int
                    _ = grid[lo][hi]
                    return -1
                }
                """;
        CodeAnalysis a = analyze("search.go", code, "return mid");
        assertEquals(Set.of("mid"), a.indexVars.get("nums"));
        assertTrue(a.indexVars.get("grid").containsAll(Set.of("lo")));
        assertFalse(a.referenced.contains("middle"));
        assertEquals(2, a.anchorFor("nums"));
    }

    public void testRust() {
        String code = """
                impl Solution {
                    pub fn two_sum(v: Vec<i32>, s: String) -> bool {
                        let (mut i, mut j) = (0usize, v.len() - 1);
                        while i < j {
                            if v[i as usize] + v[j] == 0 { return true; }
                            let b = s.as_bytes()[k];
                            let c = s.chars().nth(m).unwrap();
                            i += 1;
                        }
                        false
                    }
                }
                """;
        CodeAnalysis a = analyze("lib.rs", code, "i += 1");
        assertEquals(Set.of("i", "j", "k", "m"), a.indexVars.get("s") == null ? null : union(a.indexVars.get("v"), a.indexVars.get("s")));
        assertEquals(Set.of("k", "m"), a.indexVars.get("s"));
    }

    public void testKotlinUsesRealFunctionScope() {
        String code = """
                fun other(arr: IntArray) { val x = arr[q] }

                fun reverse(s: CharArray) {
                    var left = 0
                    var right = s.size - 1
                    while (left < right) {
                        val tmp = s[left]
                        s[left++] = s[right]
                        s[right--] = tmp
                    }
                }
                """;
        CodeAnalysis a = analyze("Rev.kt", code, "val tmp");
        assertEquals(Set.of("left", "right"), a.indexVars.get("s"));
        assertNull("other functions are not part of the analysis", a.indexVars.get("arr"));
        assertEquals(2, a.anchorFor("s"));
        assertEquals(3, a.anchorFor("left"));
    }

    public void testJavaStillUsesPsi() {
        String code = """
                class A {
                    int f(int[] nums, String s) {
                        int i = 0, j = nums.length - 1;
                        java.util.List<Integer> list = null;
                        return nums[i] + s.charAt(j) + list.get(i);
                    }
                }
                """;
        CodeAnalysis a = analyze("A.java", code, "return");
        assertEquals(Set.of("i"), a.indexVars.get("nums"));
        assertEquals(Set.of("j"), a.indexVars.get("s"));
        assertEquals(Set.of("i"), a.indexVars.get("list"));
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        java.util.Set<String> u = new java.util.HashSet<>(a);
        u.addAll(b);
        return u;
    }
}
