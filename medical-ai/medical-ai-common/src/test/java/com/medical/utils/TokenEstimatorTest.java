package com.medical.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Token 估算规则单测。 */
class TokenEstimatorTest {

    @Test
    void emptyOrNullIsZero() {
        assertEquals(0, TokenEstimator.tokens(null));
        assertEquals(0, TokenEstimator.tokens(""));
        assertEquals(0, TokenEstimator.tokens("   \n\t "));
    }

    @Test
    void chineseCountsOneTokenPerChar() {
        TokenEstimator.Estimate est = TokenEstimator.estimate("高血压怎么控制");
        assertEquals(7, est.characters());
        assertEquals(7, est.cjkCharacters());
        assertEquals(0, est.otherCharacters());
        assertEquals(7, est.tokens());
    }

    @Test
    void englishCountsFourCharsPerTokenCeil() {
        TokenEstimator.Estimate est = TokenEstimator.estimate("hello world");
        assertEquals(11, est.characters());
        assertEquals(0, est.cjkCharacters());
        assertEquals(10, est.otherCharacters());
        assertEquals(3, est.tokens());
    }

    @Test
    void mixedTextCombinesBothRules() {
        // 2 个中文 + 8 个英文字符（2 token）= 4，空格不计
        TokenEstimator.Estimate est = TokenEstimator.estimate("痛风 ABCDEFGH");
        assertEquals(11, est.characters());
        assertEquals(2, est.cjkCharacters());
        assertEquals(8, est.otherCharacters());
        assertEquals(4, est.tokens());
    }

    @Test
    void fullWidthPunctuationCountsAsCjk() {
        TokenEstimator.Estimate est = TokenEstimator.estimate("你好，世界！");
        assertEquals(6, est.cjkCharacters());
        assertEquals(6, est.tokens());
    }
}
