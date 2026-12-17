package com.lumie.exam.domain.vo;

/** Cell indices refer to the ordered draft, before unused phone columns are removed. */
public record OmrIssue(String code, Integer question, Integer count, Integer cell) {
    public static OmrIssue of(String code) {
        return new OmrIssue(code, null, null, null);
    }

    public boolean editable() {
        return "OUTSIDE".equals(code) || "OVERLAP".equals(code);
    }
}
