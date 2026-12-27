package com.fangxuele.tool.push.maintenance;

import org.apache.ibatis.type.*;
import java.sql.*;

/** Only account_config is encrypted; MyBatis callers continue to receive JSON. */
public final class AccountCredentialTypeHandler extends BaseTypeHandler<String> {
    @Override public void setNonNullParameter(PreparedStatement statement,int i,String value,JdbcType type)throws SQLException{
        statement.setString(i,ClassicCredentials.local().protect(value));
    }
    @Override public String getNullableResult(ResultSet result,String column)throws SQLException{return ClassicCredentials.local().reveal(result.getString(column));}
    @Override public String getNullableResult(ResultSet result,int column)throws SQLException{return ClassicCredentials.local().reveal(result.getString(column));}
    @Override public String getNullableResult(CallableStatement statement,int column)throws SQLException{return ClassicCredentials.local().reveal(statement.getString(column));}
}
