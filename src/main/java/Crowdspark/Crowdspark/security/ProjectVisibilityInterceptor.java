package Crowdspark.Crowdspark.security;

import Crowdspark.Crowdspark.entity.Project;
import Crowdspark.Crowdspark.entity.type.ProjectStatus;
import Crowdspark.Crowdspark.repository.ProjectRepository;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Updates, milestones, comments, reviews, rewards and the funding stream of a
 * campaign that is not public (draft, in review, rejected) are only for its
 * creator and administrators. Same public statuses as the campaign page itself.
 */
@Component
public class ProjectVisibilityInterceptor implements HandlerInterceptor {

    private static final Set<ProjectStatus> PUBLIC = Set.of(
            ProjectStatus.APPROVED, ProjectStatus.FUNDED, ProjectStatus.FAILED, ProjectStatus.CLOSED);
    private static final Pattern PROJECT_ID = Pattern.compile("/api/v1/projects/(\\d{1,18})/");

    // Optional only so that web-layer tests can start without a database.
    private final ObjectProvider<ProjectRepository> projects;

    public ProjectVisibilityInterceptor(ObjectProvider<ProjectRepository> projects) {
        this.projects = projects;
    }

    @Override
    public boolean preHandle(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                             @NonNull Object handler) {
        String method = request.getMethod();
        if (request.getDispatcherType() != DispatcherType.REQUEST && request.getDispatcherType() != DispatcherType.FORWARD) {
            return true;
        }
        if (!method.equals("GET") && !method.equals("POST")) return true;

        Matcher matcher = PROJECT_ID.matcher(request.getRequestURI());
        ProjectRepository repository = projects.getIfAvailable();
        if (repository == null || !matcher.find()) return true;

        Project project = repository.findById(Long.parseLong(matcher.group(1))).orElse(null);
        if (project == null || PUBLIC.contains(project.getStatus()) || mayManage(project)) return true;

        // 404, not 403: do not confirm that a hidden campaign exists.
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found");
    }

    private static boolean mayManage(Project project) {
        Authentication user = SecurityContextHolder.getContext().getAuthentication();
        if (user == null || !(user.getPrincipal() instanceof String username)) return false;
        if (user.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) return true;
        return project.getCreator() != null && username.equals(project.getCreator().getUsername());
    }
}
