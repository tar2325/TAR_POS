import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { authInterceptor } from '../interceptors/auth.interceptor';
import { AUTH_STORAGE_KEY } from '../constants/auth.constants';
import { PRINTER_AGENT_URL, resolvePrinterUrl } from '../utils/printer-url.util';
import { PRINTER_BASE_URL, PrinterService } from './printer.service';

describe('resolvePrinterUrl', () => {
  it('uses the helper on this computer when the page comes from the cloud', () => {
    expect(resolvePrinterUrl('tar-pos-frontend.onrender.com', '/api/v1')).toBe(PRINTER_AGENT_URL);
    expect(resolvePrinterUrl('tar-pos.onrender.com', '/api/v1')).toBe(PRINTER_AGENT_URL);
  });

  it('keeps using the backend when the page is served inside the shop', () => {
    expect(resolvePrinterUrl('localhost', '/api/v1')).toBe('/api/v1');
    expect(resolvePrinterUrl('192.168.1.20', '/api/v1')).toBe('/api/v1');
  });
});

describe('PrinterService through the helper', () => {
  let http: HttpTestingController;
  let service: PrinterService;

  beforeEach(() => {
    localStorage.setItem(
      AUTH_STORAGE_KEY,
      JSON.stringify({ accessToken: 'real-token', refreshToken: 'r', user: { id: 1 } }),
    );
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        { provide: PRINTER_BASE_URL, useValue: PRINTER_AGENT_URL },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    service = TestBed.inject(PrinterService);
  });

  afterEach(() => localStorage.clear());

  it('asks the helper for the printer without sending the login token', () => {
    service.refreshStatus().subscribe();
    const req = http.expectOne(`${PRINTER_AGENT_URL}/printer/status`);
    expect(req.request.headers.has('Authorization')).toBe(false);
    req.flush({ connected: true, name: 'XP-58', port: 'USB', paperWidth: 384, direct: true });
    expect(service.status().connected).toBe(true);
  });

  it('tells the cashier to open the helper when it does not answer', () => {
    service.refreshStatus().subscribe();
    http
      .expectOne(`${PRINTER_AGENT_URL}/printer/status`)
      .error(new ProgressEvent('error'), { status: 0 });
    expect(service.status().connected).toBe(false);
    expect(service.problem()).toContain('โปรแกรมช่วยพิมพ์');
  });

  it('blames the cable when the helper answers but finds no printer', () => {
    service.refreshStatus().subscribe();
    http
      .expectOne(`${PRINTER_AGENT_URL}/printer/status`)
      .flush({ connected: false, name: 'XP-58', port: 'USB', paperWidth: 384, direct: true });
    expect(service.problem()).toContain('สาย USB');
  });
});
