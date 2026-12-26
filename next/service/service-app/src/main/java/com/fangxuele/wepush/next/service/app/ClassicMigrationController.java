package com.fangxuele.wepush.next.service.app;

import com.fangxuele.wepush.next.service.application.ApplicationProblem;
import com.fangxuele.wepush.next.service.api.ClassicMigrationApi;
import com.fangxuele.wepush.next.service.domain.WorkspaceId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/** Admin-only: never open a path on behalf of a browser or change the Classic source DB. */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/classic-migration")
final class ClassicMigrationController {
    private final ClassicMigrationService migration;
    ClassicMigrationController(ClassicMigrationService migration) { this.migration=migration; }

    @PostMapping(value="/preview",consumes=MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ClassicMigrationApi.Preview preview(@PathVariable String workspaceId,@RequestParam(required=false) String scheduleTimezone,HttpServletRequest request,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        return migration.preview(new WorkspaceId(workspaceId),read(request),scheduleTimezone);
    }
    @PostMapping(value="/commit",consumes=MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ClassicMigrationApi.Result commit(@PathVariable String workspaceId,@RequestParam String fingerprint,
                                          @RequestParam(defaultValue="false") boolean backupConfirmed,@RequestParam(required=false) String scheduleTimezone,HttpServletRequest request,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        return migration.commit(new WorkspaceId(workspaceId),read(request),fingerprint,backupConfirmed,scheduleTimezone);
    }
    private static ClassicMigrationReader.Source read(HttpServletRequest request) {
        try (var body=request.getInputStream()) {return ClassicMigrationReader.read(body,request.getContentLengthLong());}
        catch(IOException failure) {throw new ApplicationProblem(ApplicationProblem.Kind.BAD_REQUEST,"CLASSIC_FILE_INVALID","Classic database upload could not be read");}
    }
}
