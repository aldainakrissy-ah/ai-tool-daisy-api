package com.example.ai.tool.analysis.ai_tool_daisy_api.controller;

import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt2RunDto;
import com.example.ai.tool.analysis.ai_tool_daisy_api.pojo.Prompt2RunRequest;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2RunService;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2RunService.Client;
import com.example.ai.tool.analysis.ai_tool_daisy_api.service.Prompt2RunService.Submit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Starting and reading Prompt 2 runs: required and optional fields, and the answers' HTTP status. */
@ExtendWith(MockitoExtension.class)
class Prompt2RunControllerTest {

    @Mock
    private Prompt2RunService runService;
    @InjectMocks
    private Prompt2RunController controller;

    private Client started(Prompt2RunRequest request, boolean existing) {
        when(runService.submit(any())).thenReturn(new Submit(Prompt2RunDto.builder().runId("r-1").status("QUEUED").build(), existing));
        ResponseEntity<Prompt2RunDto> response = controller.start(request);
        assertEquals(existing ? HttpStatus.OK : HttpStatus.ACCEPTED, response.getStatusCode());
        ArgumentCaptor<Client> client = ArgumentCaptor.forClass(Client.class);
        verify(runService).submit(client.capture());
        return client.getValue();
    }

    @Test
    void aNewRunIsAcceptedWithTheTrimmedIdsAndWithoutAProfessionalAsClient() {
        Client client = started(new Prompt2RunRequest(" c-1 ", " client@example.org ", null, null, " "), false);

        assertEquals(new Client("c-1", "client@example.org", null, null, Prompt1RunController.NO_PROFESSIONAL), client);
    }

    @Test
    void theRunningRunIsReturnedWithOk() {
        Client client = started(new Prompt2RunRequest("c-1", "client@example.org", "Test Client", "p-1", "Prof"), true);

        assertEquals(new Client("c-1", "client@example.org", "Test Client", "p-1", "Prof"), client);
    }

    @Test
    void idAndEmailAreRequired() {
        assertThrows(IllegalArgumentException.class, () -> controller.start(new Prompt2RunRequest(null, "client@example.org", null, null, null)));
        assertThrows(IllegalArgumentException.class, () -> controller.start(new Prompt2RunRequest("c-1", " ", null, null, null)));
        verifyNoInteractions(runService);
    }

    @Test
    void aMissingRunOrResultIsNotFound() {
        when(runService.status("x")).thenReturn(Optional.empty());
        when(runService.latest("c-1")).thenReturn(Optional.empty());

        assertEquals(HttpStatus.NOT_FOUND, controller.get("x").getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, controller.latest("c-1").getStatusCode());
    }

    @Test
    void runsAreListedByClientOrElseByProfessional() {
        when(runService.listForClient("c-1", 5)).thenReturn(List.of());
        when(runService.listForProfessional("Prof", 20)).thenReturn(List.of());

        assertEquals(HttpStatus.OK, controller.list(" c-1 ", "Prof", 5).getStatusCode());
        assertEquals(HttpStatus.OK, controller.list(null, "Prof", 20).getStatusCode());
        assertThrows(IllegalArgumentException.class, () -> controller.list(" ", null, 20));
        verify(runService).listForClient("c-1", 5);
        verify(runService).listForProfessional("Prof", 20);
    }
}
