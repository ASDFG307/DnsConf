package com.novibe.dns.next_dns.service;

import com.novibe.common.base_structures.BypassRoute;
import com.novibe.common.config.EnvironmentVariables;
import com.novibe.common.service.ExcludeRedirectCheckService;
import com.novibe.common.util.HostsCompressor;
import com.novibe.common.util.Log;
import com.novibe.common.exception.ProfileSetupException;
import com.novibe.dns.next_dns.http.NextDnsRewriteClient;
import com.novibe.dns.next_dns.http.dto.request.CreateRewriteDto;
import com.novibe.dns.next_dns.http.dto.response.rewrite.RewriteDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static java.util.Objects.nonNull;

@Service
@RequiredArgsConstructor
public class NextDnsRewriteService {

    private static final int NEXT_DNS_REWRITE_LIMIT = 500;

    private final NextDnsRewriteClient nextDnsRewriteClient;
    private final ExcludeRedirectCheckService excludeRedirectCheckService;

    public Map<String, CreateRewriteDto> buildNewRewrites(List<BypassRoute> overrides) {
        Map<String, CreateRewriteDto> rewriteDtos = new LinkedHashMap<>();
        overrides.forEach(route -> rewriteDtos.putIfAbsent(route.website(), new CreateRewriteDto(route.website(), route.ip())));
        return rewriteDtos;
    }

    public List<CreateRewriteDto> cleanupOutdatedAndExcluded(Map<String, CreateRewriteDto> newRewriteRequests) {
        return cleanupOutdatedAndExcluded(newRewriteRequests, EnvironmentVariables.COMPRESS);
    }

    public List<CreateRewriteDto> cleanupOutdatedAndExcluded(
            Map<String, CreateRewriteDto> newRewriteRequests,
            boolean compressionEnabled) {
        List<RewriteDto> existingRewrites = getExistingRewrites();
        List<String> compressionIds = List.of();

        if (isRequiresCompression(existingRewrites, compressionEnabled)) {
            Log.common("Compression enabled, but existing rewrites are not compressed yet.");
            Log.io("Removing %s existing rewrites to apply compression".formatted(existingRewrites.size()));
            compressionIds = existingRewrites.stream().map(RewriteDto::id).toList();
            existingRewrites = List.of();
        }

        List<String> outdatedIds = new ArrayList<>();
        List<String> ignoredIds = new ArrayList<>();

        for (RewriteDto existingRewrite : existingRewrites) {
            String domain = existingRewrite.name();
            String oldIp = existingRewrite.content();
            if (excludeRedirectCheckService.shouldExclude(domain)) {
                ignoredIds.add(existingRewrite.id());
                newRewriteRequests.remove(domain);
                continue;
            }
            CreateRewriteDto request = newRewriteRequests.get(domain);
            if (nonNull(request) && !request.content().equals(oldIp)) {
                outdatedIds.add(existingRewrite.id());
            } else {
                if (nonNull(request)) {
                    newRewriteRequests.remove(domain);
                } else {
                    outdatedIds.add(existingRewrite.id());
                }
            }
        }
        newRewriteRequests.keySet().removeIf(excludeRedirectCheckService::shouldExclude);

        List<CreateRewriteDto> rewritesToCreate = List.copyOf(newRewriteRequests.values());
        int rewritesAfterCleanup =
                existingRewrites.size() - outdatedIds.size() - ignoredIds.size() + rewritesToCreate.size();
        if (rewritesAfterCleanup > NEXT_DNS_REWRITE_LIMIT) {
            throw ProfileSetupException.noStackTrace(
                    "NextDNS rewrite limit exceeded: %s rewrites would remain, limit is %s. Enable COMPRESS or reduce REDIRECT."
                            .formatted(rewritesAfterCleanup, NEXT_DNS_REWRITE_LIMIT));
        }

        if (!compressionIds.isEmpty()) {
            nextDnsRewriteClient.deleteRewritesByIds(compressionIds);
        }
        if (!outdatedIds.isEmpty()) {
            Log.io("Removing %s outdated rewrites from NextDNS".formatted(outdatedIds.size()));
            nextDnsRewriteClient.deleteRewritesByIds(outdatedIds);
        }
        if (!ignoredIds.isEmpty()) {
            Log.io("Removing %s excluded rewrites from NextDNS".formatted(ignoredIds.size()));
            nextDnsRewriteClient.deleteRewritesByIds(ignoredIds);
        }
        return rewritesToCreate;
    }

    public List<RewriteDto> getExistingRewrites() {
        Log.io("Fetching existing rewrites from NextDNS");
        return nextDnsRewriteClient.fetchRewrites();
    }

    public void saveRewrites(List<CreateRewriteDto> createRewriteDtos) {
        Log.io("Saving %s new rewrites to NextDNS...".formatted(createRewriteDtos.size()));
        nextDnsRewriteClient.saveRewrites(createRewriteDtos);
    }

    public void removeAll() {
        Log.io("Fetching existing rewrites from NextDNS");
        List<RewriteDto> list = nextDnsRewriteClient.fetchRewrites();
        List<String> ids = list.stream().map(RewriteDto::id).toList();
        Log.io("Removing rewrites from NextDNS");
        nextDnsRewriteClient.deleteRewritesByIds(ids);
    }

    public boolean isRequiresCompression(List<RewriteDto> existingRewrites) {
        return isRequiresCompression(existingRewrites, EnvironmentVariables.COMPRESS);
    }

    public boolean isRequiresCompression(List<RewriteDto> existingRewrites, boolean compressionEnabled) {
        if (compressionEnabled) {
            ArrayList<BypassRoute> routes = existingRewrites.stream()
                    .map(rewriteDto -> new BypassRoute(rewriteDto.content(), rewriteDto.name()))
                    .collect(Collectors.toCollection(ArrayList::new));
            HostsCompressor.compress(routes);

            return existingRewrites.size() != routes.size();
        }
        return false;
    }

}
