package com.enterprise.fashion.ecommerce.category.qualification;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.function.UnaryOperator;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCallback;
import org.springframework.jdbc.core.PreparedStatementCreator;

public final class CategoryJdbcObservation extends JdbcTemplate {
    private final UnaryOperator<String> projection;
    private final java.util.function.BiConsumer<String, Method> observer;

    public CategoryJdbcObservation(DataSource source, UnaryOperator<String> projection,
                                   java.util.function.BiConsumer<String, Method> observer) {
        super(source);
        this.projection = projection;
        this.observer = observer;
    }

    @Override
    public <T> T execute(PreparedStatementCreator creator, PreparedStatementCallback<T> callback) {
        return super.execute(connection -> creator.createPreparedStatement(observe(connection)), callback);
    }

    private Connection observe(Connection connection) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                (self, method, arguments) -> {
                    if (method.getName().equals("prepareStatement")) {
                        String original = (String) arguments[0];
                        arguments[0] = projection.apply(original);
                        var statement = (PreparedStatement) invoke(connection, method, arguments);
                        return Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
                                new Class<?>[]{PreparedStatement.class}, (proxy, statementMethod, parameters) -> {
                                    if (statementMethod.getName().startsWith("execute")) {
                                        observer.accept(original, statementMethod);
                                    }
                                    Object result = invoke(statement, statementMethod, parameters);
                                    if (statementMethod.getName().startsWith("set") && parameters != null
                                            && parameters.length >= 2 && parameters[0] instanceof Integer) {
                                        observer.accept(original, statementMethod);
                                    }
                                    return result;
                                });
                    }
                    return invoke(connection, method, arguments);
                });
    }

    private static Object invoke(Object delegate, Method method, Object[] arguments) throws Throwable {
        try {
            return method.invoke(delegate, arguments);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }
}
