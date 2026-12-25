package dev.mssql2postgres.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import dev.mssql2postgres.mapper.project.JavaCallers;
import java.util.List;
import org.junit.jupiter.api.Test;

class JavaCallersTest {

    private static final String DAO = "interface StockDao { void used(); void unused(); }";
    private static final String OTHER = "interface OrderDao { void unused(); }";
    private static final String SERVICE = "class S { StockDao stockDao; OrderDao orderDao; void f() {"
            + " stockDao.used(); orderDao.unused(); // stockDao.unused()\n } }";

    private final JavaCallers callers = new JavaCallers(List.of(DAO, OTHER, SERVICE), null);

    @Test
    void looksAtTheTypeOfTheVariable() {
        assertThat(callers.mayBeUsed("a.StockDao", "used")).isTrue();
        assertThat(callers.mayBeUsed("a.StockDao", "unused")).isFalse();
        assertThat(callers.mayBeUsed("a.OrderDao", "unused")).isTrue();
    }

    @Test
    void doesNotGuessWithoutTheInterface() {
        assertThat(callers.mayBeUsed("a.MissingDao", "any")).isTrue();
    }

    @Test
    void doesNotGuessForInheritedMethods() {
        JavaCallers inherited = new JavaCallers(List.of("interface StockDao extends BaseDao<Stock> { }"), null);
        assertThat(inherited.mayBeUsed("a.StockDao", "add")).isTrue();
    }
}
