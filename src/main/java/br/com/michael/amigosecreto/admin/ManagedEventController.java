package br.com.michael.amigosecreto.admin;

import br.com.michael.amigosecreto.admin.dto.AddParticipantForm;
import br.com.michael.amigosecreto.admin.dto.EditEventForm;
import br.com.michael.amigosecreto.admin.dto.ExclusionGroupForm;
import br.com.michael.amigosecreto.common.RuleViolationException;
import br.com.michael.amigosecreto.common.security.AccountPrincipal;
import br.com.michael.amigosecreto.draw.DrawImpossibleException;
import br.com.michael.amigosecreto.draw.DrawService;
import br.com.michael.amigosecreto.event.Event;
import br.com.michael.amigosecreto.event.EventService;
import br.com.michael.amigosecreto.exclusion.ExclusionGroupService;
import br.com.michael.amigosecreto.notification.NotificationService;
import br.com.michael.amigosecreto.participant.ParticipantService;
import jakarta.validation.Valid;
import java.util.HashSet;
import java.util.UUID;
import org.springframework.beans.propertyeditors.StringTrimmerEditor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Painel de gestão do evento autenticado ({@code /app/events/{id}}). Toda ação
 * valida posse por {@code (id, owner_id)} e responde {@code 404} para outro
 * organizador.
 */
@Controller
@RequestMapping("/app/events/{id}")
public class ManagedEventController {

    private final EventService eventService;
    private final ParticipantService participantService;
    private final ExclusionGroupService exclusionGroupService;
    private final DrawService drawService;
    private final NotificationService notificationService;
    private final AdminDashboardAssembler dashboardAssembler;

    public ManagedEventController(
            EventService eventService,
            ParticipantService participantService,
            ExclusionGroupService exclusionGroupService,
            DrawService drawService,
            NotificationService notificationService,
            AdminDashboardAssembler dashboardAssembler) {
        this.eventService = eventService;
        this.participantService = participantService;
        this.exclusionGroupService = exclusionGroupService;
        this.drawService = drawService;
        this.notificationService = notificationService;
        this.dashboardAssembler = dashboardAssembler;
    }

    @InitBinder({"addParticipantForm"})
    public void trimEmail(WebDataBinder binder) {
        binder.registerCustomEditor(String.class, "email", new StringTrimmerEditor(true));
    }

    @GetMapping
    public String dashboard(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            Model model) {
        return renderDashboard(principal.getId(), id, model);
    }

    @PostMapping("/edit")
    public String editDetails(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            @Valid @ModelAttribute("editEventForm") EditEventForm form,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("editEventForm", form);
            return renderDashboard(principal.getId(), id, model);
        }

        try {
            eventService.updateManagedDetails(
                    id, principal.getId(), form.name(), form.eventDate(), form.suggestedValue());
            redirectAttributes.addFlashAttribute("message", "Dados do evento atualizados.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/archive")
    public String archive(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            RedirectAttributes redirectAttributes) {
        try {
            eventService.archiveManaged(id, principal.getId());
            redirectAttributes.addFlashAttribute(
                    "message",
                    "Evento arquivado. O painel está em modo somente leitura.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/unarchive")
    public String unarchive(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            RedirectAttributes redirectAttributes) {
        try {
            eventService.unarchiveManaged(id, principal.getId());
            redirectAttributes.addFlashAttribute("message", "Evento desarquivado.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/participants")
    public String addParticipant(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            @Valid @ModelAttribute("addParticipantForm") AddParticipantForm form,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("addParticipantForm", form);
            return renderDashboard(principal.getId(), id, model);
        }

        try {
            participantService.addByOwner(
                    id, principal.getId(), form.name(), form.email(), form.wishlist());
            redirectAttributes.addFlashAttribute("message", "Participante adicionado.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/participants/{participantId}/delete")
    public String removeParticipant(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            @PathVariable UUID participantId,
            RedirectAttributes redirectAttributes) {
        try {
            participantService.removeByOwner(id, principal.getId(), participantId);
            redirectAttributes.addFlashAttribute("message", "Participante removido.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/participants/{participantId}/email/resend")
    public String resendParticipantEmail(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            @PathVariable UUID participantId,
            RedirectAttributes redirectAttributes) {
        try {
            notificationService.resendForParticipantByOwner(
                    id, principal.getId(), participantId);
            redirectAttributes.addFlashAttribute("message", "E-mail reenfileirado.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/exclusions")
    public String createExclusionGroup(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            @Valid @ModelAttribute("exclusionGroupForm") ExclusionGroupForm form,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("exclusionGroupForm", form);
            return renderDashboard(principal.getId(), id, model);
        }

        try {
            exclusionGroupService.createByOwner(
                    id, principal.getId(), form.label(), new HashSet<>(form.memberIds()));
            redirectAttributes.addFlashAttribute("message", "Restrição criada.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/exclusions/{groupId}/delete")
    public String removeExclusionGroup(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            @PathVariable UUID groupId,
            RedirectAttributes redirectAttributes) {
        try {
            exclusionGroupService.removeByOwner(id, principal.getId(), groupId);
            redirectAttributes.addFlashAttribute("message", "Restrição removida.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/draw")
    public String draw(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            RedirectAttributes redirectAttributes) {
        try {
            drawService.drawByOwner(id, principal.getId());
            redirectAttributes.addFlashAttribute("message", "Sorteio realizado.");
        } catch (DrawImpossibleException | RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/redraw")
    public String redraw(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            RedirectAttributes redirectAttributes) {
        try {
            drawService.redrawByOwner(id, principal.getId());
            redirectAttributes.addFlashAttribute("message", "Sorteio refeito.");
        } catch (DrawImpossibleException | RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/reopen")
    public String reopen(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            RedirectAttributes redirectAttributes) {
        try {
            eventService.reopenManaged(id, principal.getId());
            redirectAttributes.addFlashAttribute("message", "Evento reaberto para edição.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/registration")
    public String setRegistration(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            @RequestParam("open") boolean open,
            RedirectAttributes redirectAttributes) {
        try {
            eventService.setRegistrationManaged(id, principal.getId(), open);
            redirectAttributes.addFlashAttribute(
                    "message", open ? "Inscrições abertas." : "Inscrições encerradas.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/invite/regenerate")
    public String regenerateInvite(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            RedirectAttributes redirectAttributes) {
        try {
            eventService.regenerateInviteCodeManaged(id, principal.getId());
            redirectAttributes.addFlashAttribute("message", "Link de convite atualizado.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToEvent(id, redirectAttributes);
    }

    @PostMapping("/delete")
    public String delete(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            RedirectAttributes redirectAttributes) {
        eventService.deleteManaged(id, principal.getId());
        redirectAttributes.addFlashAttribute("message", "Evento apagado.");
        return "redirect:/app";
    }

    private String renderDashboard(UUID ownerId, UUID eventId, Model model) {
        Event event = eventService.byIdAndOwner(eventId, ownerId);
        return dashboardAssembler.populateAndRender(
                event, "/app/events/" + event.getId(), true, model);
    }

    private static String redirectToEvent(UUID id, RedirectAttributes redirectAttributes) {
        redirectAttributes.addAttribute("id", id);
        return "redirect:/app/events/{id}";
    }
}
