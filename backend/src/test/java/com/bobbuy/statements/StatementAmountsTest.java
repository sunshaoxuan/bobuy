package com.bobbuy.statements;

import static com.bobbuy.statements.StatementAmounts.calculate;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class StatementAmountsTest {
    @Test void carryAdjustmentsAndChange() {
        var first = calculate(0,1600,null,1000);
        assertEquals(-600,first.closing());
        var second = calculate(first.closing(),2100,null,2700);
        assertEquals(2700,second.due());
        assertEquals(0,second.closing());
        assertEquals(8500,calculate(200,8700,null,9000).due());
        assertEquals(500,calculate(200,8700,null,9000).closing());
        assertEquals(0,calculate(200,8700,null,8500).closing());
        assertEquals(300,calculate(500,800,200L,600).closing());
        assertEquals(-300,calculate(-500,800,200L,1000).closing());
        assertEquals(1200,calculate(300,1500,null,900).due());
        assertEquals(-300,calculate(300,1500,null,900).closing());
        assertEquals(0,calculate(900,800,null,0).due());
        assertThrows(IllegalArgumentException.class, () -> calculate(-10,800,11L,0));
    }
}
