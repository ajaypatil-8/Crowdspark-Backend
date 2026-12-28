// src/main/java/Crowdspark/Crowdspark/service/impl/ProjectServiceImpl.java
// CHANGES:
//   exploreProjects() now routes to FTS query when keyword is present,
//   falls back to JPQL query for no-keyword browsing (better performance).
//   Added ENDING_SOON sort option.
//   Added minGoal/maxGoal in-memory filtering.

package Crowdspark.Crowdspark.service.impl;

import Crowdspark.Crowdspark.dto.CreateProjectRequest;
import Crowdspark.Crowdspark.dto.CreatorProjectResponse;
import Crowdspark.Crowdspark.dto.ExploreRequest;
import Crowdspark.Crowdspark.dto.ProjectFeedResponse;
import Crowdspark.Crowdspark.dto.ProjectFullDetailsResponse;
import Crowdspark.Crowdspark.entity.Category;
import Crowdspark.Crowdspark.entity.Project;
import Crowdspark.Crowdspark.entity.ProjectMedia;
import Crowdspark.Crowdspark.entity.User;
import Crowdspark.Crowdspark.entity.type.MediaUsage;
import Crowdspark.Crowdspark.entity.type.PaymentStatus;
import Crowdspark.Crowdspark.entity.type.ProjectStatus;
import Crowdspark.Crowdspark.dto.RewardTierRequest;
import Crowdspark.Crowdspark.dto.RewardTierResponse;
import Crowdspark.Crowdspark.entity.RewardTier;
import Crowdspark.Crowdspark.repository.CategoryRepository;
import Crowdspark.Crowdspark.repository.DonationRepository;
import Crowdspark.Crowdspark.repository.ProjectRepository;
import Crowdspark.Crowdspark.repository.RewardTierRepository;
import Crowdspark.Crowdspark.repository.UserRepository;
import Crowdspark.Crowdspark.service.AiService;
import Crowdspark.Crowdspark.service.ProjectService;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ProjectServiceImpl implements ProjectService {

    private final ProjectRepository    projectRepository;
    private final UserRepository       userRepository;
    private final CategoryRepository   categoryRepository;
    private final RewardTierRepository rewardTierRepository;
    private final DonationRepository   donationRepository;
    private final AiService            aiService; // Feature #43 — queues async fraud scan on submission
    private final Crowdspark.Crowdspark.metrics.PlatformMetrics platformMetrics; // <- Feature #31

    // Statuses publicly viewable on the detail page
    private static final Set<ProjectStatus> VIEWABLE = Set.of(
            ProjectStatus.APPROVED, ProjectStatus.FUNDED,
            ProjectStatus.FAILED,   ProjectStatus.CLOSED
    );

    // ── createProject ─────────────────────────────────────────────────────────

    @Override
    @Transactional
    @CacheEvict(value = {"exploreFeed", "projectDetails"}, allEntries = true)
    public Long createProject(CreateProjectRequest request, Long creatorId) {
        User creator = userRepository.findById(creatorId)
                .orElseThrow(() -> new RuntimeException("Creator not found"));

        List<Category> categories = categoryRepository.findAllById(request.getCategoryIds());
        if (categories.isEmpty()) throw new RuntimeException("Invalid categories");

        Project project = new Project();
        project.setTitle(request.getTitle());
        project.setShortDescription(request.getShortDescription());
        project.setFullDescription(request.getFullDescription());
        project.setLocation(request.getLocation());
        project.setGoalAmount(request.getGoalAmount());
        project.setDeadline(request.getDeadline());
        project.setStatus(ProjectStatus.PENDING);
        project.setCreator(creator);
        project.setCategories(categories);

        boolean hasThumbnail = false;
        for (CreateProjectRequest.ProjectMediaRequest m : request.getMedia()) {
            ProjectMedia media = new ProjectMedia();
            media.setMediaUrl(m.getMediaUrl());
            media.setMediaType(m.getMediaType());
            media.setUsage(m.getUsage());
            media.setDisplayOrder(m.getDisplayOrder());
            media.setProject(project);
            if (m.getUsage() == MediaUsage.THUMBNAIL) hasThumbnail = true;
            project.getMedia().add(media);
        }
        if (!hasThumbnail) throw new RuntimeException("Project must have at least one THUMBNAIL image");

        Project saved = projectRepository.save(project);
        platformMetrics.recordProjectSubmitted();
        aiService.queueFraudScan(saved.getId());             // Feature #43 — async, never blocks this request
        aiService.queueProjectModerationScan(saved.getId()); // Feature #45 — same, separate check

        if (request.getRewardTiers() != null) {
            for (RewardTierRequest t : request.getRewardTiers()) {
                RewardTier tier = new RewardTier();
                tier.setTitle(t.getTitle());
                tier.setDescription(t.getDescription());
                tier.setMinimumAmount(t.getMinimumAmount());
                // BUG FIX (Feature #24): this creation path (initial campaign
                // setup) had the exact same gap as RewardTierServiceImpl.add()
                // -- estimatedDelivery/limitedQuantity were captured on the
                // request but never mapped onto the entity. A brand new tier
                // has no claims yet, so quantityAvailable starts equal to
                // the full limit (null stays null -- unlimited).
                tier.setEstimatedDelivery(t.getEstimatedDelivery());
                tier.setLimitedQuantity(t.getLimitedQuantity());
                tier.setQuantityAvailable(t.getLimitedQuantity());
                tier.setProject(saved);
                rewardTierRepository.save(tier);
            }
        }
        return saved.getId();
    }

    // ── getProjectFeed ────────────────────────────────────────────────────────

    @Override
    public List<ProjectFeedResponse> getProjectFeed() {
        return projectRepository.findByStatusOrderByCreatedAtDesc(ProjectStatus.APPROVED)
                .stream().map(this::toFeedResponse).toList();
    }

    // ── getCreatorProjects ────────────────────────────────────────────────────

    @Override
    public List<CreatorProjectResponse> getCreatorProjects(Long creatorId) {
        User creator = userRepository.findById(creatorId)
                .orElseThrow(() -> new RuntimeException("Creator not found"));
        return projectRepository.findByCreatorOrderByCreatedAtDesc(creator)
                .stream().map(p -> {
                    String thumb = p.getMedia().stream()
                            .filter(m -> m.getUsage() == MediaUsage.THUMBNAIL)
                            .map(ProjectMedia::getMediaUrl).findFirst().orElse(null);
                    return CreatorProjectResponse.builder()
                            .id(p.getId()).title(p.getTitle())
                            .thumbnailUrl(thumb)
                            .goalAmount(p.getGoalAmount())
                            .currentAmount(p.getCurrentAmount())
                            .status(p.getStatus().name())
                            .rejectionReason(p.getRejectionReason())
                            .createdAt(p.getCreatedAt())
                            .deadline(p.getDeadline())
                            .build();
                }).toList();
    }

    // ── getProjectDetails ─────────────────────────────────────────────────────

    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = "projectDetails", key = "#projectId")
    public ProjectFullDetailsResponse getProjectDetails(Long projectId) {
        Project p = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));

        if (!VIEWABLE.contains(p.getStatus())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not available");
        }

        return mapProjectDetails(p, false);
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectFullDetailsResponse getOwnProjectDetails(Long projectId, Long creatorId) {
        Project p = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        if (!java.util.Objects.equals(p.getCreator().getId(), creatorId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found");
        }
        return mapProjectDetails(p, true);
    }

    private ProjectFullDetailsResponse mapProjectDetails(Project p, boolean owner) {
        Long projectId = p.getId();
        String categoryName = p.getCategories().isEmpty() ? null
                : p.getCategories().get(0).getName();

        String thumbnail = null;
        List<String> previewVideos = new ArrayList<>(), galleryImages = new ArrayList<>(),
                storyImages = new ArrayList<>();
        for (ProjectMedia m : p.getMedia()) {
            if (m.getUsage() == MediaUsage.THUMBNAIL)     thumbnail = m.getMediaUrl();
            if (m.getUsage() == MediaUsage.CARD_VIDEO)    previewVideos.add(m.getMediaUrl());
            if (m.getUsage() == MediaUsage.GALLERY_IMAGE) galleryImages.add(m.getMediaUrl());
            if (m.getUsage() == MediaUsage.STORY_IMAGE)   storyImages.add(m.getMediaUrl());
        }

        int fundedPct = p.getGoalAmount() > 0
                ? (int) ((p.getCurrentAmount() / p.getGoalAmount()) * 100) : 0;
        long daysLeft = ChronoUnit.DAYS.between(LocalDateTime.now(), p.getDeadline());
        long backers  = donationRepository.countByProject_IdAndPaymentStatus(
                projectId, PaymentStatus.SUCCESS);

        List<RewardTierResponse> rewards = rewardTierRepository.findByProject_Id(projectId)
                .stream().map(t -> RewardTierResponse.builder()
                        .id(t.getId()).title(t.getTitle())
                        .description(t.getDescription())
                        .minimumAmount(t.getMinimumAmount())
                        .estimatedDelivery(t.getEstimatedDelivery())
                        .limitedQuantity(t.getLimitedQuantity())
                        .quantityAvailable(t.getQuantityAvailable())
                        .soldOut(t.getLimitedQuantity() != null && t.getQuantityAvailable() != null && t.getQuantityAvailable() <= 0)
                        .build()).toList();

        return ProjectFullDetailsResponse.builder()
                .id(p.getId()).title(p.getTitle())
                .shortDescription(p.getShortDescription())
                .fullDescription(p.getFullDescription())
                .category(categoryName)
                .status(p.getStatus().name())
                .rejectionReason(owner ? p.getRejectionReason() : null)
                .goalAmount(p.getGoalAmount()).currentAmount(p.getCurrentAmount())
                .fundedPercentage(fundedPct).daysLeft(daysLeft)
                .deadline(p.getDeadline())
                .thumbnailUrl(thumbnail).previewVideos(previewVideos)
                .galleryImages(galleryImages).storyImages(storyImages)
                .rewards(rewards).backersCount(backers)
                .creator(ProjectFullDetailsResponse.CreatorDto.builder()
                        .id(p.getCreator().getId())
                        .username(p.getCreator().getUsername())
                        .profileImage(p.getCreator().getProfileImageUrl())
                        .about(p.getCreator().getAbout()).build())
                .build();
    }

    // ── exploreProjects — UPGRADED WITH FTS ───────────────────────────────────

    @Override
    public Page<ProjectFeedResponse> exploreProjects(ExploreRequest request) {
        String keyword = (request.getKeyword() != null && !request.getKeyword().isBlank())
                ? request.getKeyword().trim() : null;

        String sort = request.getSort() != null
                ? request.getSort().toUpperCase() : "NEWEST";

        Page<Project> projects;

        if (keyword != null) {
            // ── FTS path: keyword present → use PostgreSQL full-text search ──
            // No sort-based Pageable needed — ORDER BY is in the native query
            Pageable pageable = PageRequest.of(request.getPage(), request.getSize());
            // AUDIT FIX (Feature #16): escape SQL LIKE wildcard characters so a
            // search for e.g. "50%" or "a_b" matches those literal characters
            // instead of "%" / "_" being interpreted as LIKE wildcards.
            projects = projectRepository.searchWithFts(
                    request.getCategoryId(), escapeLikeWildcards(keyword), sort,
                    request.getMinGoal(), request.getMaxGoal(), pageable);

        } else {
            // ── Browse path: no keyword → use fast JPQL + in-DB sorting ──────
            Sort springSort = switch (sort) {
                case "MOST_FUNDED", "TRENDING" ->
                        Sort.by(Sort.Direction.DESC, "currentAmount");
                case "ENDING_SOON" ->
                        Sort.by(Sort.Direction.ASC, "deadline");
                default ->
                        Sort.by(Sort.Direction.DESC, "createdAt");
            };
            Pageable pageable = PageRequest.of(request.getPage(), request.getSize(), springSort);
            projects = projectRepository.findForExplore(
                    request.getCategoryId(), null,
                    request.getMinGoal(), request.getMaxGoal(), pageable);
        }

        // AUDIT FIX (Feature #16): minGoal/maxGoal used to be filtered here, in
        // Java, AFTER the query above had already paginated — which meant
        // Page's totalElements/totalPages reflected only what survived
        // filtering on the one page already fetched (silently under-reporting
        // how many matching projects exist, and never even considering
        // matches sitting on further pages). Both queries now filter on goal
        // range themselves, so `projects` is already correct as-is — no
        // further filtering needed here.
        return projects.map(this::toFeedResponse);
    }

    /** Escapes %, _, and \ so they're treated as literal characters in a SQL LIKE pattern. */
    private String escapeLikeWildcards(String input) {
        return input
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    // ── Cache eviction ────────────────────────────────────────────────────────

    @CacheEvict(value = {"projectDetails", "exploreFeed"}, allEntries = true)
    public void evictProjectCaches() { }

    // ── Shared feed mapper ────────────────────────────────────────────────────

    private ProjectFeedResponse toFeedResponse(Project p) {
        String thumbnail = null, previewVideo = null;
        for (ProjectMedia m : p.getMedia()) {
            if (m.getUsage() == MediaUsage.THUMBNAIL)  thumbnail    = m.getMediaUrl();
            if (m.getUsage() == MediaUsage.CARD_VIDEO) previewVideo = m.getMediaUrl();
        }

        int fundedPct = p.getGoalAmount() > 0
                ? (int) ((p.getCurrentAmount() / p.getGoalAmount()) * 100) : 0;
        long daysLeft = ChronoUnit.DAYS.between(LocalDateTime.now(), p.getDeadline());
        String cat    = p.getCategories().isEmpty() ? null : p.getCategories().get(0).getName();
        long backers  = donationRepository.countByProject_IdAndPaymentStatus(
                p.getId(), PaymentStatus.SUCCESS);

        return ProjectFeedResponse.builder()
                .id(p.getId()).title(p.getTitle())
                .shortDescription(p.getShortDescription())
                .category(cat)
                .thumbnailUrl(thumbnail).previewVideoUrl(previewVideo)
                .goalAmount(p.getGoalAmount()).currentAmount(p.getCurrentAmount())
                .fundedPercentage(fundedPct).daysLeft((int) daysLeft)
                .backersCount(backers)
                .creator(ProjectFeedResponse.CreatorDto.builder()
                        .id(p.getCreator().getId())
                        .username(p.getCreator().getUsername())
                        .profileImage(p.getCreator().getProfileImageUrl())
                        .about(p.getCreator().getAbout())
                        .joinedAt(null).totalProjects(0L).totalBackers(0L)
                        .build())
                .build();
    }
}