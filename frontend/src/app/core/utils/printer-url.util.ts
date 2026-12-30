/** โปรแกรมช่วยพิมพ์ในคอมร้าน (scripts/printer-agent) */
export const PRINTER_AGENT_URL = 'http://localhost:9110';

const SHOP_HOST = /^(localhost|127\.0\.0\.1|192\.168\..+|10\..+|172\.(1[6-9]|2\d|3[01])\..+)$/;

/**
 * backend ในร้านต่อ USB ได้เอง แต่ backend บนคลาวด์มองไม่เห็นเครื่องพิมพ์
 * หน้าเว็บจากคลาวด์จึงต้องคุยกับโปรแกรมช่วยพิมพ์ในคอมที่เปิดเว็บอยู่
 */
export function resolvePrinterUrl(host: string, apiUrl: string): string {
  return !host || SHOP_HOST.test(host) ? apiUrl : PRINTER_AGENT_URL;
}
