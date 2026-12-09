export type LandingStrength = { title: string; text: string };

/** Nội dung trang giới thiệu trả về từ shop-info. */
export type LandingContent = {
  heroTitle: string;
  heroSubtitle: string;
  ctaHeader: string;
  ctaPrimary: string;
  categoriesTitle: string;
  contactTitle: string;
  contactDescription: string;
  privacyNote: string;
  formSubmitLabel: string;
  formSuccessTitle: string;
  formSuccessDescription: string;
  formAgainLabel: string;
  strengths: LandingStrength[];
};
