package com.agentinvest.controller;

import com.agentinvest.watchlist.WatchlistDomainService;
import com.agentinvest.watchlist.entity.WatchlistStock;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WatchlistControllerTest {

    @Test
    void shouldResolvePathVariableForGetGroupStocks() throws Exception {
        WatchlistDomainService watchlistService = mock(WatchlistDomainService.class);
        when(watchlistService.getGroupStocks(7L)).thenReturn(List.of(new WatchlistStock()));
        WatchlistController controller = new WatchlistController(watchlistService);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

        mockMvc.perform(get("/api/watchlist/groups/7/stocks"))
                .andExpect(status().isOk());

        verify(watchlistService).getGroupStocks(7L);
    }

    @Test
    void shouldReturnAllStocksWithoutGroupFanOut() throws Exception {
        WatchlistDomainService watchlistService = mock(WatchlistDomainService.class);
        when(watchlistService.getAllStocks()).thenReturn(List.of(new WatchlistStock()));
        WatchlistController controller = new WatchlistController(watchlistService);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

        mockMvc.perform(get("/api/watchlist/stocks"))
                .andExpect(status().isOk());

        verify(watchlistService).getAllStocks();
    }
}
