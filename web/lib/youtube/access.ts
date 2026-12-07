/** Independent parent opt-in. Missing/null is disabled on kids profiles. */
export function canProfileOpenYoutube(profile: {isKidsProfile?:boolean; allowKidsYoutube?:boolean|null} | null | undefined): boolean {
  return !!profile && (profile.isKidsProfile !== true || profile.allowKidsYoutube === true);
}
