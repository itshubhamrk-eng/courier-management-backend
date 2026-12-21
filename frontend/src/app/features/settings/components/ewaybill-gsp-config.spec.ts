import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { NotificationService } from '@core/services/notification.service';
import { EwayBillConfigService } from '../ewaybill-config.service';
import { EwayBillGspConfig } from './ewaybill-gsp-config';

const account = { id: 'g1', gstin: '27AAPFU0939F1ZV', enabled: true, mode: 'PRODUCTION', gspProvider: 'GENERIC', transporterId: null, apiUsername: 'u',
  apiPasswordConfigured: true, clientId: null, clientSecretConfigured: false, remarks: null, blockedAt: null as string | null, blockedReason: null as string | null };

describe('EwayBillGspConfig', () => {
  const service = { list: vi.fn(), create: vi.fn(), update: vi.fn(), test: vi.fn() };

  function create() {
    TestBed.configureTestingModule({ providers: [{ provide: EwayBillConfigService, useValue: service }, { provide: NotificationService, useValue: { success: vi.fn(), error: vi.fn() } }] });
    const f = TestBed.createComponent(EwayBillGspConfig);
    f.detectChanges();
    const el = f.nativeElement as HTMLElement;
    const button = (label: string) => Array.from(el.querySelectorAll('button')).find((b) => b.textContent!.trim().startsWith(label))!;
    return { f, el, button, text: () => el.textContent!.replace(/\s+/g, ' ') };
  }

  beforeEach(() => { vi.clearAllMocks(); service.list.mockReturnValue(of([account])); });

  it('tests the saved account and shows what the GSP said', () => {
    service.test.mockReturnValue(of({ ok: true, message: 'Login accepted.' }));
    const { f, button, text } = create();
    button('Test connection').click();
    f.detectChanges();
    expect(service.test).toHaveBeenCalledWith('g1');
    expect(text()).toContain('Login accepted.');
  });

  it('cannot test while something is not saved', () => {
    const { f, el, button } = create();
    expect(button('Test connection').disabled).toBe(false);
    const user = el.querySelector<HTMLInputElement>('input[maxlength="100"]')!;
    user.value = 'other'; user.dispatchEvent(new Event('input')); f.detectChanges();
    expect(button('Test connection').disabled).toBe(true);
    user.value = 'u'; user.dispatchEvent(new Event('input')); f.detectChanges();
    expect(button('Test connection').disabled).toBe(false);
  });

  it('a new account must be saved before it can be tested', () => {
    service.list.mockReturnValue(of([]));
    const { f, button } = create();
    button('+ Add GSTIN').click();
    f.detectChanges();
    expect(button('Test connection').disabled).toBe(true);
  });

  it('shows why a blocked account is blocked, until a test gets through', () => {
    service.list.mockReturnValue(of([{ ...account, blockedAt: '2026-12-21T10:00:00Z', blockedReason: 'Invalid password' }]));
    service.test.mockReturnValue(of({ ok: true, message: 'Login accepted.' }));
    const { f, el, button } = create();
    expect(el.querySelector('[role=alert]')!.textContent).toContain('Invalid password');
    button('Test connection').click();
    f.detectChanges();
    expect(el.querySelector('[role=alert]')).toBeNull();
  });
});
