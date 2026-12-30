package com.medical.common;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedJdbcTypes;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

/**
 * PostgreSQL JSONB 列与 Java String 的映射（V2 的 medical_chunk.context_meta）。
 *
 * <p>PostgreSQL JDBC 驱动默认把 String 参数当作 varchar 发送，直接写入 jsonb 列会报
 * "column is of type jsonb but expression is of type character varying"。这里用
 * {@code setObject(index, value, Types.OTHER)} 让驱动以 unspecified 类型发送，
 * 由服务端按目标列隐式转换，无需在 JDBC URL 追加 stringtype=unspecified，
 * 也不依赖编译期不可见的 PGobject（postgresql 依赖为 runtime scope）。</p>
 *
 * <p>读取时 jsonb 由 getString 返回原始 JSON 文本，配合
 * {@code @TableName(autoResultMap = true)} 与 {@code @TableField(typeHandler = ...)} 使用。</p>
 */
@MappedJdbcTypes(JdbcType.OTHER)
public class JsonbStringTypeHandler extends BaseTypeHandler<String> {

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
