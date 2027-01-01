import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '@env/environment';
import { BulkBookingService } from './bulk-booking.service';

describe('BulkBookingService', () => {
  const base = environment.apiBaseUrl;
  let service: BulkBookingService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(BulkBookingService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('parse posts the file and mode as form data', () => {
    const file = new File(['x'], 'b.xlsx');
    service.parse(file, 'CASH').subscribe();
    const req = http.expectOne(`${base}/shipments/bulk/parse`);
    expect(req.request.method).toBe('POST');
    const body = req.request.body as FormData;
    expect(body.get('file')).toBe(file);
    expect(body.get('mode')).toBe('CASH');
    req.flush({ success: true, data: { rows: [], fileErrors: [] } });
  });

  it('book posts the request to /shipments/bulk/book', () => {
    service.book({ mode: 'TBB', branchId: 'b1', customerId: 'c1', bookedAt: 'CUSTOMER', rows: [] }).subscribe();
    const req = http.expectOne(`${base}/shipments/bulk/book`);
    expect(req.request.body.customerId).toBe('c1');
    expect(req.request.body.bookedAt).toBe('CUSTOMER');
    req.flush({ success: true, data: [] });
  });

  it('template downloads the mode template as a blob', () => {
    service.template('TBB').subscribe();
    const req = http.expectOne((r) => r.url === `${base}/shipments/bulk/template`);
    expect(req.request.params.get('mode')).toBe('TBB');
    expect(req.request.responseType).toBe('blob');
    req.flush(new Blob());
  });
});
