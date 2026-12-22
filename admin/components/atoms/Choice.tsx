import { SelectField } from "@/components/atoms/SelectField";
export function Choice({ label, value, choices, onChange }: {
  label: string; value: string; choices: Record<string, string>; onChange: (value: string) => void;
}) {
  return <label>{label}<SelectField value={value} onValueChange={value => onChange(value)}>
    {Object.entries(choices).map(([key, name]) => <option key={key} value={key}>{name}</option>)}
  </SelectField></label>;
}
