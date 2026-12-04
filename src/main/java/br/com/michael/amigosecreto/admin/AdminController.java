package br.com.michael.amigosecreto.admin;

import br.com.michael.amigosecreto.admin.dto.AddParticipantForm;
import br.com.michael.amigosecreto.admin.dto.ExclusionGroupForm;
import br.com.michael.amigosecreto.admin.dto.SendLinksForm;
import br.com.michael.amigosecreto.common.RuleViolationException;
import br.com.michael.amigosecreto.common.security.CsrfTokens;
import br.com.michael.amigosecreto.draw.DrawImpossibleException;
import br.com.michael.amigosecreto.draw.DrawService;
import br.com.michael.amigosecreto.event.Event;
import br.com.michael.amigosecreto.event.EventService;
import br.com.michael.amigosecreto.exclusion.ExclusionGroupService;
import br.com.michael.amigosecreto.invite.InviteService;
import br.com.michael.amigosecreto.notification.NotificationService;
import br.com.michael.amigosecreto.participant.Participant;
import br.com.michael.amigosecreto.participant.ParticipantService;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.UUID;
import org.springframework.beans.propertyeditors.StringTrimmerEditor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AdminController {

    private final EventService eventService;
    private final ParticipantService participantService;
    private final InviteService inviteService;
    private final ExclusionGroupService exclusionGroupService;
    private final DrawService drawService;
    private final NotificationService notificationService;
    private final OrganizerLinksMailer organizerLinksMailer;
    private final AdminDashboardAssembler dashboardAssembler;

    public AdminController(
            EventService eventService,
            ParticipantService participantService,
            InviteService inviteService,
            ExclusionGroupService exclusionGroupService,
            DrawService drawService,
            NotificationService notificationService,
            OrganizerLinksMailer organizerLinksMailer,
            AdminDashboardAssembler dashboardAssembler) {
        this.eventService = eventService;
        this.participantService = participantService;
        this.inviteService = inviteService;
        this.exclusionGroupService = exclusionGroupService;
        this.drawService = drawService;
        this.notificationService = notificationService;
        this.organizerLinksMailer = organizerLinksMailer;
        this.dashboardAssembler = dashboardAssembler;
    }

    /** O e-mail chega com espaços do formulário; valida já sem eles. */
    @InitBinder({"addParticipantForm", "sendLinksForm"})
    public void trimEmail(WebDataBinder binder) {
        binder.registerCustomEditor(String.class, "email", new StringTrimmerEditor(true));
    }

    @GetMapping("/admin/{adminToken}")
    public String dashboard(@PathVariable String adminToken, CsrfToken csrfToken, Model model) {
        // Token inválido responde 404 sem alocar sessão; o CSRF só é materializado
        // depois da validação e antes de a view começar a ser escrita.
        Event event = eventService.byAdminToken(adminToken);
        CsrfTokens.materializeBeforeRender(csrfToken);
        return renderDashboard(event, adminToken, model);
    }

    /** Download dos três links do organizador; o token já é a credencial. */
    @GetMapping("/admin/{adminToken}/links.txt")
    public ResponseEntity<String> downloadLinks(@PathVariable String adminToken) {
        Event event = eventService.byAdminToken(adminToken);
        Participant organizer = eventService.organizerOf(event);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"amigo-secreto-links.txt\"")
                .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                .body(inviteService.organizerLinksText(event, organizer));
    }

    /**
     * Envio avulso dos links para o e-mail digitado. Não persiste o endereço:
     * é um botão de conveniência, não recuperação de conta.
     */
    @PostMapping("/admin/{adminToken}/links/email")
    public String sendLinksByEmail(
            @PathVariable String adminToken,
            @Valid @ModelAttribute("sendLinksForm") SendLinksForm form,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("sendLinksForm", form);
            return renderDashboard(adminToken, model);
        }

        Event event = eventService.byAdminToken(adminToken);
        Participant organizer = eventService.organizerOf(event);
        OrganizerLinksMailer.Result result =
                organizerLinksMailer.send(event, organizer, form.email());

        if (result.disabled()) {
            redirectAttributes.addFlashAttribute(
                    "error",
                    "O envio de e-mail está desativado neste ambiente. Baixe o TXT dos links.");
        } else if (result.quotaExceeded()) {
            redirectAttributes.addFlashAttribute(
                    "error",
                    "O limite diário de envio de e-mails foi atingido. Baixe o TXT dos links.");
        } else if (result.accepted() && result.sandbox()) {
            redirectAttributes.addFlashAttribute(
                    "message",
                    "Links aceitos em modo sandbox; nenhum e-mail será entregue.");
        } else if (result.accepted()) {
            redirectAttributes.addFlashAttribute(
                    "message", "Links enviados para o e-mail informado.");
        } else {
            redirectAttributes.addFlashAttribute(
                    "error",
                    "Não foi possível enviar os links. Baixe o TXT e tente novamente.");
        }
        return redirectToDashboard(adminToken, redirectAttributes);
    }

    @PostMapping("/admin/{adminToken}/participants")
    public String addParticipant(
            @PathVariable String adminToken,
            @Valid @ModelAttribute("addParticipantForm") AddParticipantForm form,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("addParticipantForm", form);
            return renderDashboard(adminToken, model);
        }

        Event event = eventService.byAdminToken(adminToken);
        try {
            participantService.addByOrganizer(event, form.name(), form.email(), form.wishlist());
            redirectAttributes.addFlashAttribute("message", "Participante adicionado.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToDashboard(adminToken, redirectAttributes);
    }

    @PostMapping("/admin/{adminToken}/participants/{id}/delete")
    public String removeParticipant(
            @PathVariable String adminToken,
            @PathVariable UUID id,
            RedirectAttributes redirectAttributes) {
        Event event = eventService.byAdminToken(adminToken);
        try {
            participantService.remove(event, id);
            redirectAttributes.addFlashAttribute("message", "Participante removido.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToDashboard(adminToken, redirectAttributes);
    }

    @PostMapping("/admin/{adminToken}/participants/{id}/email/resend")
    public String resendParticipantEmail(
            @PathVariable String adminToken,
            @PathVariable UUID id,
            RedirectAttributes redirectAttributes) {
        Event event = eventService.byAdminToken(adminToken);
        try {
            notificationService.resendForParticipant(event, id);
            redirectAttributes.addFlashAttribute("message", "E-mail reenfileirado.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToDashboard(adminToken, redirectAttributes);
    }

    @PostMapping("/admin/{adminToken}/exclusions")
    public String createExclusionGroup(
            @PathVariable String adminToken,
            @Valid @ModelAttribute("exclusionGroupForm") ExclusionGroupForm form,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("exclusionGroupForm", form);
            return renderDashboard(adminToken, model);
        }

        Event event = eventService.byAdminToken(adminToken);
        try {
            exclusionGroupService.create(event, form.label(), new HashSet<>(form.memberIds()));
            redirectAttributes.addFlashAttribute("message", "Restrição criada.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToDashboard(adminToken, redirectAttributes);
    }

    @PostMapping("/admin/{adminToken}/exclusions/{id}/delete")
    public String removeExclusionGroup(
            @PathVariable String adminToken,
            @PathVariable UUID id,
            RedirectAttributes redirectAttributes) {
        Event event = eventService.byAdminToken(adminToken);
        try {
            exclusionGroupService.remove(event, id);
            redirectAttributes.addFlashAttribute("message", "Restrição removida.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToDashboard(adminToken, redirectAttributes);
    }

    @PostMapping("/admin/{adminToken}/draw")
    public String draw(
            @PathVariable String adminToken,
            RedirectAttributes redirectAttributes) {
        try {
            drawService.drawByAdminToken(adminToken);
            redirectAttributes.addFlashAttribute("message", "Sorteio realizado.");
        } catch (DrawImpossibleException | RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToDashboard(adminToken, redirectAttributes);
    }

    @PostMapping("/admin/{adminToken}/redraw")
    public String redraw(
            @PathVariable String adminToken,
            RedirectAttributes redirectAttributes) {
        try {
            drawService.redrawByAdminToken(adminToken);
            redirectAttributes.addFlashAttribute("message", "Sorteio refeito.");
        } catch (DrawImpossibleException | RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToDashboard(adminToken, redirectAttributes);
    }

    @PostMapping("/admin/{adminToken}/reopen")
    public String reopen(
            @PathVariable String adminToken,
            RedirectAttributes redirectAttributes) {
        try {
            eventService.reopenByAdminToken(adminToken);
            redirectAttributes.addFlashAttribute("message", "Evento reaberto para edição.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToDashboard(adminToken, redirectAttributes);
    }

    @PostMapping("/admin/{adminToken}/registration")
    public String setRegistration(
            @PathVariable String adminToken,
            @RequestParam("open") boolean open,
            RedirectAttributes redirectAttributes) {
        try {
            eventService.setRegistrationByAdminToken(adminToken, open);
            redirectAttributes.addFlashAttribute(
                    "message", open ? "Inscrições abertas." : "Inscrições encerradas.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToDashboard(adminToken, redirectAttributes);
    }

    @PostMapping("/admin/{adminToken}/invite/regenerate")
    public String regenerateInvite(
            @PathVariable String adminToken,
            RedirectAttributes redirectAttributes) {
        try {
            eventService.regenerateInviteCodeByAdminToken(adminToken);
            redirectAttributes.addFlashAttribute("message", "Link de convite atualizado.");
        } catch (RuleViolationException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
        }
        return redirectToDashboard(adminToken, redirectAttributes);
    }

    @PostMapping("/admin/{adminToken}/delete")
    public String delete(@PathVariable String adminToken, RedirectAttributes redirectAttributes) {
        eventService.deleteByAdminToken(adminToken);
        redirectAttributes.addFlashAttribute("message", "Evento apagado.");
        return "redirect:/";
    }

    private String renderDashboard(String adminToken, Model model) {
        Event event = eventService.byAdminToken(adminToken);
        return renderDashboard(event, adminToken, model);
    }

    private String renderDashboard(Event event, String adminToken, Model model) {
        return dashboardAssembler.populateAndRender(event, "/admin/" + adminToken, false, model);
    }

    private String redirectToDashboard(String adminToken, RedirectAttributes redirectAttributes) {
        redirectAttributes.addAttribute("adminToken", adminToken);
        return "redirect:/admin/{adminToken}";
    }
}
