import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { DailyPuzzle } from './daily/DailyPuzzle';
import './styles.css';

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <DailyPuzzle />
  </StrictMode>,
);
