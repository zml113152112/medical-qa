package com.medical.common;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

/**
 * pgvector 向量字面量写入处理器。
 *
 * <p>PostgreSQL 的 vector 类型不能用 setString 写入；用 setObject(..., Types.OTHER)
 * 让驱动把参数按 unknown 类型发送，由 pgvector 输入函数解析 "[0.1,0.2,...]"，
 * 与 JsonbStringTypeHandler 处理 JSONB 是同一套路（见 docs/phase3-rag-design.md 4.4）。</p>
 */
public class VectorStringTypeHandler extends BaseTypeHandler<String> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType)
            throws SQLException {
        ps.setObject(i, parameter, Types.OTHER);
    }

    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return rs.getString(columnName);
    }

    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return rs.getString(columnIndex);
    }

    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return cs.getString(columnIndex);
    }
}
