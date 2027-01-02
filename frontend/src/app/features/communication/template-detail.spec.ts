import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { AuthService } from '@core/auth/auth.service';
import { BreadcrumbService } from '@core/services/breadcrumb.service';
import { NotificationService } from '@core/services/notification.service';
import { DialogService } from '@shared/components/ui-dialog/dialog.service';
import { CommunicationService } from './communication.service';
import { TemplateDetail } from './template-detail';
import { AUTH_TEMPLATE_TEXT } from './template-preview';

const stored = {
  id: 't1', eventType: 'CUSTOM', channel: 'WHATSAPP', templateName: 'ambox_login_code', subject: null,
  content: 'Hi {{customerName}}, your AWB {{trackingNumber}} is booked.', status: 'ACTIVE', version: 3,
  category: 'UTILITY', language: 'en_US', headerText: 'Shipment', footerText: 'Thanks',
  buttons: [{ type: 'URL', text: 'Track', url: 'https://x.in/{{trackingNumber}}', phoneNumber: null }], variableSamples: {},
  metaStatus: null
};

describe('TemplateDetail — Authentication category', () => {
  const service = { getTemplate: vi.fn(), updateTemplate: vi.fn(), submitTemplateToMeta: vi.fn(), createTemplate: vi.fn() };
  const notify = { success: vi.fn(), error: vi.fn() };

  function create(template: Record<string, unknown>) {
    service.getTemplate.mockReturnValue(of(template));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap({ id: 't1' }) } } },
        { provide: CommunicationService, useValue: service },
        { provide: NotificationService, useValue: notify },
        { provide: BreadcrumbService, useValue: { set: vi.fn() } },
        { provide: AuthService, useValue: { companyName: signal('Ambox'), companyLogo: signal(null) } },
        { provide: DialogService, useValue: { confirm: vi.fn() } }
      ]
    });
    const f = TestBed.createComponent(TemplateDetail);
    f.detectChanges();
    const el = f.nativeElement as HTMLElement;
    const text = () => el.textContent!.replace(/\s+/g, ' ');
    const button = (label: string) => Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim().endsWith(label))!;
    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    const form = (f.componentInstance as any).form;
    return { f, el, text, button, form };
  }

  beforeEach(() => {
    vi.clearAllMocks();
    TestBed.resetTestingModule();
  });

  it('hides the message, header, footer, buttons and samples, and explains the fixed text', () => {
    const { el, text } = create({ ...stored, category: 'AUTHENTICATION', content: AUTH_TEMPLATE_TEXT });
    expect(el.querySelector('#tpl-content')).toBeNull();
    expect(el.querySelector('#tpl-header')).toBeNull();
    expect(el.querySelector('#tpl-footer')).toBeNull();
    expect(text()).not.toContain('Add link button');
    expect(text()).not.toContain('Sample values');
    expect(text()).toContain("Meta fixes the text of login-code templates: '*123456* is your verification code. For your security, do not share this code.' The code expires in 10 minutes. It has a Copy code button.");
  });

  it('previews the text Meta will send', () => {
    const { el } = create({ ...stored, category: 'AUTHENTICATION', content: AUTH_TEMPLATE_TEXT });
    const preview = el.querySelector('app-phone-preview')!.textContent!.replace(/\s+/g, ' ');
    expect(preview).toContain('123456 is your verification code. For your security, do not share this code.');
    expect(preview).toContain('This code expires in 10 minutes.');
    expect(preview).toContain('Copy code');
    expect(preview).not.toContain('Shipment');
    expect(preview).not.toContain('Track');
  });

  it('the checks pass and Submit to Meta is not blocked', () => {
    service.submitTemplateToMeta.mockReturnValue(of({ ...stored, category: 'AUTHENTICATION', metaStatus: 'PENDING' }));
    const { el, button, f } = create({ ...stored, category: 'AUTHENTICATION', content: AUTH_TEMPLATE_TEXT });
    expect(el.querySelectorAll('.checks li.bad')).toHaveLength(0);
    expect(el.textContent).not.toContain('1–1024');
    expect(button('Submit to Meta').disabled).toBe(false);
    button('Submit to Meta').click();
    f.detectChanges();
    expect(service.submitTemplateToMeta).toHaveBeenCalledWith('t1');
  });

  it('choosing Authentication fills the message with the fixed text so Save works', () => {
    service.updateTemplate.mockImplementation((_id: string, body: Record<string, unknown>) => of({ ...stored, ...body, version: 4 }));
    const { form, f, button, el } = create({ ...stored });
    form.get('category').markAsDirty(); // as the select does: dirty first, then the value
    form.get('category').setValue('AUTHENTICATION');
    f.detectChanges();
    expect(el.querySelector('#tpl-content')).toBeNull();
    expect(form.valid).toBe(true);
    button('Save').click();
    f.detectChanges();
    const body = service.updateTemplate.mock.calls[0][1];
    expect(body.category).toBe('AUTHENTICATION');
    expect(body.content).toBe(AUTH_TEMPLATE_TEXT);
    expect(body.headerText).toBe('');
    expect(body.footerText).toBe('');
    expect(body.buttons).toEqual([]);
  });

  it('going back to Utility restores the message that was there', () => {
    const { form, f, el } = create({ ...stored });
    form.get('category').setValue('AUTHENTICATION');
    f.detectChanges();
    form.get('category').setValue('UTILITY');
    f.detectChanges();
    expect(form.get('content').value).toBe(stored.content);
    expect(el.querySelector('#tpl-content')).not.toBeNull();
  });
});
