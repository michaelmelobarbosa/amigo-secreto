package br.com.michael.amigosecreto.admin;

import br.com.michael.amigosecreto.admin.dto.ClaimEventForm;
import br.com.michael.amigosecreto.admin.dto.CreateManagedEventForm;
import br.com.michael.amigosecreto.common.RuleViolationException;
import br.com.michael.amigosecreto.common.security.AccountPrincipal;
import br.com.michael.amigosecreto.event.CreateManagedEventCommand;
import br.com.michael.amigosecreto.event.Event;
import br.com.michael.amigosecreto.event.EventService;
import br.com.michael.amigosecreto.event.dto.EventSummary;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Dashboard multi-evento do organizador autenticado ({@code /app}) e fluxos de
 * criação e vinculação de eventos.
 */
@Controller
@RequestMapping("/app")
public class DashboardController {

    private final EventService eventService;

    public DashboardController(EventService eventService) {
        this.eventService = eventService;
    }

    @GetMapping
    public String dashboard(@AuthenticationPrincipal AccountPrincipal principal, Model model) {
        List<EventSummary> all = eventService.summariesForOwner(principal.getId());
        List<EventSummary> active = all.stream().filter(s -> !s.isArchived()).toList();
        List<EventSummary> archived = all.stream().filter(EventSummary::isArchived).toList();

        model.addAttribute("accountName", principal.getName());
        model.addAttribute("activeEvents", active);
        model.addAttribute("archivedEvents", archived);
        model.addAttribute("activeCount", active.size());
        model.addAttribute("maxActiveEvents", EventService.MAX_ACTIVE_EVENTS_PER_ACCOUNT);
        model.addAttribute(
                "canCreateEvent", active.size() < EventService.MAX_ACTIVE_EVENTS_PER_ACCOUNT);
        if (!model.containsAttribute("claimForm")) {
            model.addAttribute("claimForm", new ClaimEventForm(""));
        }
        return "app/dashboard";
    }

    @GetMapping("/events/new")
    public String newEventForm(@AuthenticationPrincipal AccountPrincipal principal, Model model) {
        model.addAttribute(
                "form",
                new CreateManagedEventForm(null, null, null, true, principal.getName()));
        return "app/new-event";
    }

    @PostMapping("/events/new")
    public String createEvent(
            @AuthenticationPrincipal AccountPrincipal principal,
            @Valid @ModelAttribute("form") CreateManagedEventForm form,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            return "app/new-event";
        }

        try {
            Event created = eventService.createManaged(
                    principal.getId(),
                    new CreateManagedEventCommand(
                            form.name(),
                            form.eventDate(),
                            form.suggestedValue(),
                            form.organizerParticipates(),
                            form.organizerName()));
            redirectAttributes.addFlashAttribute("message", "Evento criado com sucesso.");
            return "redirect:/app/events/" + created.getId();
        } catch (RuleViolationException exception) {
            model.addAttribute("error", exception.getMessage());
            return "app/new-event";
        }
    }

    @PostMapping("/events/claim")
    public String claimQuickEvent(
            @AuthenticationPrincipal AccountPrincipal principal,
            @Valid @ModelAttribute("claimForm") ClaimEventForm form,
            BindingResult bindingResult,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            redirectAttributes.addFlashAttribute(
                    "error", "Informe o link ou token do painel do evento.");
            return "redirect:/app";
        }

        try {
            Event claimed = eventService.claimQuickEvent(principal.getId(), form.tokenOrUrl());
            redirectAttributes.addFlashAttribute(
                    "message",
                    "Evento vinculado à sua conta. O link antigo de administrador foi desativado.");
            return "redirect:/app/events/" + claimed.getId();
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
            return "redirect:/app";
        }
    }
}
