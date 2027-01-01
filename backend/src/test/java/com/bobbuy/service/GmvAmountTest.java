package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.OrderHeader;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GmvAmountTest {
    @Test void unknownAmountPreventsPublishingPartialGmv() {
        var store = mock(BobbuyStore.class, CALLS_REAL_METHODS);
        var zero = new OrderHeader();
        zero.setTotalAmount(0);
        var priced = new OrderHeader();
        priced.setTotalAmount(1234.5);
        doReturn(List.of(zero, priced)).when(store).listOrders();
        assertEquals(1234.5, store.calculateGmv());
        var pending = new OrderHeader();
        pending.markAmountIncomplete();
        doReturn(List.of(priced, pending)).when(store).listOrders();
        var error = assertThrows(ApiException.class, store::calculateGmv);
        assertEquals(ErrorCode.INVALID_STATUS, error.getErrorCode());
        assertEquals("error.metrics.gmv_incomplete", error.getMessageKey());
    }
}
