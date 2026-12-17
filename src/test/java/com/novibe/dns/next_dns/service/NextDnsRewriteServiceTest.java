package com.novibe.dns.next_dns.service;

import com.novibe.common.exception.ProfileSetupException;
import com.novibe.common.service.ExcludeRedirectCheckService;
import com.novibe.dns.next_dns.http.NextDnsRewriteClient;
import com.novibe.dns.next_dns.http.dto.request.CreateRewriteDto;
import com.novibe.dns.next_dns.http.dto.response.rewrite.RewriteDto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NextDnsRewriteServiceTest {

    @Mock
    private NextDnsRewriteClient nextDnsRewriteClient;

    @Mock
    private ExcludeRedirectCheckService excludeRedirectCheckService;

    @InjectMocks
    private NextDnsRewriteService nextDnsRewriteService;

    @Test
    void removesExistingRewriteThatIsNotInDesiredList() {
        when(nextDnsRewriteClient.fetchRewrites())
                .thenReturn(List.of(new RewriteDto("stale-id", "old.example", "1.2.3.4")));
        when(excludeRedirectCheckService.shouldExclude("old.example")).thenReturn(false);
        doNothing().when(nextDnsRewriteClient).deleteRewritesByIds(anyList());

        List<CreateRewriteDto> result =
                nextDnsRewriteService.cleanupOutdatedAndExcluded(new LinkedHashMap<>(), false);

        assertTrue(result.isEmpty());
        verify(nextDnsRewriteClient).deleteRewritesByIds(List.of("stale-id"));
    }

    @Test
    void rejectsListThatWouldExceedNextDnsLimit() {
        List<RewriteDto> existing = IntStream.range(0, 500)
                .mapToObj(i -> new RewriteDto("id-" + i, "existing-" + i + ".example", "1.2.3.4"))
                .toList();
        when(nextDnsRewriteClient.fetchRewrites()).thenReturn(existing);

        Map<String, CreateRewriteDto> desired = new LinkedHashMap<>();
        existing.forEach(rewrite -> desired.put(
                rewrite.name(),
                new CreateRewriteDto(rewrite.name(), rewrite.content())));
        desired.put("new.example", new CreateRewriteDto("new.example", "1.2.3.4"));

        existing.forEach(rewrite -> when(excludeRedirectCheckService.shouldExclude(rewrite.name()))
                .thenReturn(false));

        assertThrows(ProfileSetupException.class,
                () -> nextDnsRewriteService.cleanupOutdatedAndExcluded(desired, false));
    }
}
