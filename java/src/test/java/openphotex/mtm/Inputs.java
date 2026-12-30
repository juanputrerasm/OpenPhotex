package openphotex.mtm;

import java.lang.reflect.Constructor;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import openphotex.mtm.Mtm2LevelWriter.SitTriple;
import openphotex.mtm.Mtm2LevelWriter.SitValue;
import openphotex.testing.Fixtures;

/** Writer inputs from a fixture's options: a record's components by name, a missing one null, 0 or false. */
final class Inputs {
    private Inputs() {}

    @SuppressWarnings("unchecked")
    static <T> T of(Class<T> type, Object json) {
        return (T) convert(type, json);
    }

    static <T> List<T> list(Class<T> type, Object json) {
        List<T> out = new ArrayList<>();
        for (Object item : (List<?>) json) out.add(of(type, item));
        return out;
    }

    private static Object convert(Type type, Object json) {
        if (type == double.class) return json == null ? 0.0 : Fixtures.number(json);
        if (type == int.class) return json == null ? 0 : (int) Fixtures.number(json);
        if (type == boolean.class) return Boolean.TRUE.equals(json);
        if (json == null) return null;
        if (type == Long.class) return (long) Fixtures.number(json);
        if (type == Integer.class) return (int) Fixtures.number(json);
        if (type == double[].class) return Fixtures.doubles(json);
        if (type == double[][].class) return ((List<?>) json).stream().map(Fixtures::doubles).toArray(double[][]::new);
        if (type == SitValue.class) return json instanceof String text ? SitValue.of(text) : SitValue.of((Double) json);
        if (type == SitTriple.class) {
            List<?> v = (List<?>) json;
            return new SitTriple(of(SitValue.class, v.get(0)), of(SitValue.class, v.get(1)), of(SitValue.class, v.get(2)));
        }
        if (type instanceof ParameterizedType list) {
            List<Object> out = new ArrayList<>();
            for (Object item : (List<?>) json) out.add(convert(list.getActualTypeArguments()[0], item));
            return out;
        }
        if (type instanceof Class<?> c && c.isRecord()) return record(c, (Map<?, ?>) json);
        return json;
    }

    private static Object record(Class<?> type, Map<?, ?> json) {
        RecordComponent[] components = type.getRecordComponents();
        Class<?>[] types = new Class<?>[components.length];
        Object[] values = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            values[i] = convert(components[i].getGenericType(), json.get(components[i].getName()));
        }
        try {
            Constructor<?> constructor = type.getDeclaredConstructor(types);
            constructor.setAccessible(true);
            return constructor.newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
