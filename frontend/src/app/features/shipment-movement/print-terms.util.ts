/** Terms & conditions printed on the Manifest Finalization (THC) sheet and, in English and
 *  Marathi, on the DRS sheet. One list, so the two sheets never drift apart. */
export function transportTermsEnglish(companyName: string): string[] {
  return [
    "Goods are carried entirely at the owner's risk.",
    'Driver must carry a valid driving license, RC and this Manifest Finalization for the entire trip.',
    'Vehicle and load must match the QTY and shipment list stated above at every checkpoint.',
    'Any shortage, damage or tampering of seal must be reported to the branch immediately.',
    `${companyName} is not liable for delay or loss caused by circumstances beyond its control.`,
    'Freight/other charges become payable only on safe and timely delivery at the destination branch.',
    'Driver is responsible for the vehicle, load and all documents until handover is acknowledged at destination.',
    'Any discrepancy in quantity or condition must be reported at the time of delivery.',
    "All disputes are subject to the jurisdiction of the courts at the booking branch's location."
  ];
}

/** The same terms in Marathi, item for item. */
export function transportTermsMarathi(companyName: string): string[] {
  return [
    'माल पूर्णपणे मालकाच्या जोखमीवर वाहून नेला जातो.',
    'संपूर्ण प्रवासात चालकाकडे वैध वाहन परवाना, आरसी आणि हे मॅनिफेस्ट फायनलायझेशन असणे आवश्यक आहे.',
    'प्रत्येक तपासणी नाक्यावर वाहन व माल वर नमूद केलेल्या संख्या व शिपमेंट यादीशी जुळला पाहिजे.',
    'कोणतीही कमतरता, नुकसान किंवा सीलशी छेडछाड झाल्यास त्वरित शाखेला कळवावे.',
    `नियंत्रणाबाहेरील परिस्थितीमुळे झालेल्या विलंब किंवा नुकसानीस ${companyName} जबाबदार नाही.`,
    'भाडे/इतर शुल्क केवळ गंतव्य शाखेत सुरक्षित व वेळेवर डिलिव्हरी झाल्यावरच देय होईल.',
    'गंतव्यस्थानी हस्तांतरणाची पोच मिळेपर्यंत वाहन, माल आणि सर्व कागदपत्रांची जबाबदारी चालकाची आहे.',
    'संख्या किंवा स्थितीतील कोणतीही तफावत डिलिव्हरीच्या वेळीच कळवावी.',
    'सर्व वाद बुकिंग शाखेच्या ठिकाणच्या न्यायालयांच्या अधिकारक्षेत्राच्या अधीन असतील.'
  ];
}
