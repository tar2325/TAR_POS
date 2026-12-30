package com.pos.backend;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;

/** Counts statements sent to the database: each one is a network round trip in the cloud. */
@TestConfiguration
public class TripCounter {

    private static final AtomicInteger TRIPS = new AtomicInteger();

    public static int count(Runnable work) {
        TRIPS.set(0);
        work.run();
        return TRIPS.get();
    }

    @Bean
    static BeanPostProcessor countingDataSource() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                return bean instanceof DataSource ? wrap(bean, DataSource.class) : bean;
            }
        };
    }

    private static Object wrap(Object target, Class<?> type) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (target instanceof Statement && method.getName().startsWith("execute")) {
                TRIPS.incrementAndGet();
            }
            try {
                Object result = method.invoke(target, args);
                if (method.getName().equals("unwrap")) return result;
                if (result instanceof Connection) return wrap(result, Connection.class);
                if (result instanceof PreparedStatement) return wrap(result, PreparedStatement.class);
                if (result instanceof Statement) return wrap(result, Statement.class);
                return result;
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }
}
