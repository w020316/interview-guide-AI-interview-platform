package com.example.interview.service;

import com.example.interview.entity.NotificationEntity;
import com.example.interview.entity.UserEntity;
import com.example.interview.repository.NotificationRepository;
import com.example.interview.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 提醒邮件扇出单测（v2.2.5 · 缺失功能 #7）。
 *
 * <p>锁住三条规则：
 * <ol>
 *   <li>已验证邮箱 + 邮件通道开启 → 站内提醒写入成功后同步发邮件（同一 refId 判重）；</li>
 *   <li>邮箱未绑定/未验证 → 绝不发邮件；</li>
 *   <li>投递状态回执（APPLICATION_STATUS）不走邮件，避免刷邮箱。</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("NotificationService 提醒邮件扇出（v2.2.5）")
class NotificationServiceEmailFanoutTest {

    @Mock
    private NotificationRepository repository;

    @Mock
    private MailService mailService;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private NotificationService service;

    private UserEntity user(long id, String email, boolean verified) {
        UserEntity u = new UserEntity();
        u.setId(id);
        u.setUsername("user" + id);
        u.setEmail(email);
        u.setEmailVerified(verified);
        return u;
    }

    @Test
    @DisplayName("已验证邮箱 + 邮件开启：日程提醒写入站内后同步发邮件")
    void eventReminder_sendsEmailToVerifiedUser() {
        when(mailService.enabled()).thenReturn(true);
        when(userRepository.findById(42L)).thenReturn(java.util.Optional.of(user(42L, "dev@example.com", true)));

        service.notify("42", NotificationEntity.TYPE_EVENT_REMINDER,
                "面试日程提醒", "「字节一面」将于 2027-01-02 14:00 进行", "event-1", "/calendar");

        ArgumentCaptor<String> to = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(mailService).sendMail(to.capture(), subject.capture(), html.capture());
        assertThat(to.getValue()).isEqualTo("dev@example.com");
        assertThat(subject.getValue()).contains("面试日程提醒");
        assertThat(html.getValue()).contains("字节一面").contains("https://offergo.pages.dev/calendar");
    }

    @Test
    @DisplayName("邮箱未验证：绝不发邮件")
    void unverifiedEmail_neverSends() {
        when(mailService.enabled()).thenReturn(true);
        when(userRepository.findById(7L)).thenReturn(java.util.Optional.of(user(7L, "dev@example.com", false)));

        service.notify("7", NotificationEntity.TYPE_DEADLINE_REMINDER,
                "收藏岗位截止提醒", "「Java 后端 @ 某司」3 天后截止", "deadline-1-2027-01-01", "/favorites");

        verify(mailService, never()).sendMail(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("投递状态回执不走邮件通道")
    void applicationStatus_neverEmails() {
        // 扇出先按类型短路，enabled 桩在此用不上（类型不在 EMAIL_FANOUT_TYPES 内）
        service.notifyApplicationStatus("42", 7L, "字节跳动 · 后端开发", "已回复");
        verify(mailService, never()).sendMail(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("邮件通道未开启/发送异常：静默降级，站内通知不受影响")
    void mailDisabledOrFailing_degradesQuietly() {
        // 第一次调用 enabled()=false（不发也不抛），第二次=true（走发送并抛异常）
        when(mailService.enabled()).thenReturn(false, true);
        assertThatCode(() -> service.notify("42", NotificationEntity.TYPE_EVENT_REMINDER,
                "面试日程提醒", "正文", "event-2", "/calendar")).doesNotThrowAnyException();
        verify(repository).save(any());

        when(userRepository.findById(42L)).thenReturn(java.util.Optional.of(user(42L, "dev@example.com", true)));
        org.mockito.Mockito.doThrow(new MailService.MailSendException("SMTP down"))
                .when(mailService).sendMail(anyString(), anyString(), anyString());
        assertThat(service.notify("42", NotificationEntity.TYPE_EVENT_REMINDER,
                "面试日程提醒", "正文", "event-3", "/calendar")).isTrue();
        verify(repository, org.mockito.Mockito.times(2)).save(any());
    }
}
