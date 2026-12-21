import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { WordPuzzle } from './game/WordPuzzle';
import './styles.css';

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <WordPuzzle mode={new URLSearchParams(location.search).get('mode') === 'training' ? 'TRAINING' : 'DAILY'} />
  </StrictMode>,
);
