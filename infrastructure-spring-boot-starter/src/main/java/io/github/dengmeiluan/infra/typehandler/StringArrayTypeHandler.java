package io.github.dengmeiluan.infra.typehandler;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedTypes;

import java.sql.Array;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * PG text[] ↔ String[]（V5 infra_resource_search_doc.environments）。
 * MyBatis 默认 TypeHandlerRegistry 无 String[] 处理器——resultMap 显式引用本类
 * （SearchDocMap 的 environments 列），否则解析期即抛
 * "No typehandler found for property environments"。
 *
 * <p>写入走 PG 驱动原生 setObject(String[])（createArrayOf 同源语义）；读取走
 * getArray() 取元素数组。仅 PG/PolarDB 方言可用（H2 等不适用）——Task 7 真库验证点：
 * BM25 索引列 environments 的数组写入/读回往返（含 NULL 与空数组边界）。</p>
 */
@MappedTypes(String[].class)
public class StringArrayTypeHandler extends BaseTypeHandler<String[]> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i,
            String[] parameter, JdbcType jdbcType) throws SQLException {
        ps.setObject(i, parameter);
    }

    @Override
    public String[] getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return toArray(rs.getArray(columnName));
    }

    @Override
    public String[] getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return toArray(rs.getArray(columnIndex));
    }

    @Override
    public String[] getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return toArray(cs.getArray(columnIndex));
    }

    private String[] toArray(Array array) throws SQLException {
        if (array == null) {
            return null;
        }
        try {
            return (String[]) array.getArray();
        } finally {
            array.free();
        }
    }
}
